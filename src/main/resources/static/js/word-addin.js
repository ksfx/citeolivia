/*
 * CiteOlivia Word add-in – document operations via Office.js.
 *
 * The task pane itself is server-rendered (Thymeleaf + htmx). This script only does what needs
 * Office.js: remember the project of the document, insert citations, update citations and the
 * bibliography. Citations are content controls tagged "citeolivia:cite:<referenceId>:<pages>",
 * the bibliography is a content control tagged "citeolivia:bibliography".
 */
(function () {
    "use strict";

    var TAG_CITE = "citeolivia:cite:";
    var TAG_BIB = "citeolivia:bibliography";
    var SETTING_PROJECT = "citeolivia.projectId";
    /** Text of the bibliography as last written by the add-in (to detect own text typed into it). */
    var SETTING_BIB_TEXT = "citeolivia.bibliographyText";

    var NO_ACCESS = "Du hast keinen Zugriff (mehr) auf dieses Projekt. "
        + "Bitte die Person, der das Projekt gehört, um eine Einladung.";
    var READ_ONLY = "Du hast in diesem Projekt nur Leserechte. "
        + "Den Zitierstil kann nur ändern, wer das Projekt bearbeiten darf.";

    var inWord = false;
    var base = document.body.getAttribute("data-base") || "/word";

    // ---------- helpers ----------

    function meta(name) {
        var el = document.querySelector('meta[name="' + name + '"]');
        return el ? el.getAttribute("content") : null;
    }

    function projectId() {
        var panel = document.querySelector("[data-project-id]");
        return panel ? panel.getAttribute("data-project-id") : null;
    }

    function showStatus(kind, message) {
        var el = document.getElementById("status");
        if (!el) {
            return;
        }
        el.className = el.getAttribute("data-class-" + kind) || "";
        el.textContent = message;
    }

    function clearStatus() {
        var el = document.getElementById("status");
        if (el) {
            el.className = "hidden";
            el.textContent = "";
        }
    }

    /** POST with JSON body; returns the Response. Session expired -> back to the login page. */
    function post(path, body) {
        var headers = { "Content-Type": "application/json", "X-CiteOlivia-Addin": "1" };
        headers[meta("_csrf_header")] = meta("_csrf");
        return fetch(base + "/projects/" + projectId() + path, {
            method: "POST",
            credentials: "same-origin",
            headers: headers,
            body: JSON.stringify(body)
        }).then(function (response) {
            if (response.status === 401) {
                window.location.href = base + "/login";
                throw new Error("Bitte erneut anmelden.");
            }
            if (response.status === 403) {
                // Logged in, but no (longer) access to the project: a redirect to the login would loop.
                throw new Error(NO_ACCESS);
            }
            if (!response.ok) {
                return response.text().then(function (text) {
                    throw new Error(text || "Serverfehler (" + response.status + ").");
                });
            }
            return response;
        });
    }

    function inTextCitations(citations) {
        return post("/citations", { citations: citations })
            .then(function (r) { return r.json(); })
            .then(function (data) { return data.texts; });
    }

    function bibliographyHtml(referenceIds) {
        return post("/bibliography", { referenceIds: referenceIds }).then(function (r) { return r.text(); });
    }

    function citeTag(referenceId, pages) {
        return TAG_CITE + referenceId + ":" + encodeURIComponent(pages || "");
    }

    /** {referenceId, pages} of a citation tag, or null for other content controls. */
    function parseCiteTag(tag) {
        if (!tag || tag.indexOf(TAG_CITE) !== 0) {
            return null;
        }
        var rest = tag.substring(TAG_CITE.length);
        var colon = rest.indexOf(":");
        var id = Number(colon < 0 ? rest : rest.substring(0, colon));
        if (!Number.isInteger(id) || id <= 0) {
            return null;
        }
        var pages = colon < 0 ? "" : decodeURIComponent(rest.substring(colon + 1));
        return { referenceId: id, pages: pages };
    }

    /**
     * Splits the text of a citation control into the citation itself and foreign text around it.
     * All citation styles produce exactly one parenthesized group, e.g. "(Müller, 2020, S. 3)".
     * Returns {before, after} (text outside that group), or null if the text cannot be split
     * safely (no or several top-level groups, unbalanced parentheses) – then nothing is touched.
     */
    function splitCitation(text) {
        var depth = 0;
        var start = -1;
        var groups = [];
        for (var i = 0; i < text.length; i++) {
            var ch = text.charAt(i);
            if (ch === "(") {
                if (depth === 0) {
                    start = i;
                }
                depth++;
            } else if (ch === ")") {
                depth--;
                if (depth < 0) {
                    return null;
                }
                if (depth === 0) {
                    groups.push([start, i]);
                }
            }
        }
        if (depth !== 0 || groups.length !== 1) {
            return null;
        }
        return { before: text.substring(0, groups[0][0]), after: text.substring(groups[0][1] + 1) };
    }

    function normalizeText(text) {
        return String(text == null ? "" : text).replace(/\s+/g, " ").trim();
    }

    function plural(n, one, many) {
        return n + " " + (n === 1 ? one : many);
    }

    function fail(error) {
        showStatus("error", (error && error.message) || String(error));
    }

    function requireWord() {
        if (!inWord) {
            showStatus("error", "Diese Aktion funktioniert nur innerhalb von Word.");
            return false;
        }
        return true;
    }

    // ---------- document operations ----------

    function insertCitation(referenceId) {
        if (!requireWord()) {
            return;
        }
        var pagesInput = document.getElementById("pages");
        var pages = pagesInput ? pagesInput.value.trim() : "";
        inTextCitations([{ referenceId: referenceId, pages: pages }])
            .then(function (texts) {
                var text = texts[0];
                if (!text) {
                    throw new Error("Diesen Titel gibt es im Projekt nicht mehr.");
                }
                return Word.run(function (context) {
                    // Insert at the end of the selection, so selected text is never overwritten.
                    var range = context.document.getSelection().insertText(text, "End");
                    var control = range.insertContentControl();
                    control.tag = citeTag(referenceId, pages);
                    control.title = "Zitat · CiteOlivia";
                    // Locked content: text typed next to the citation can never end up inside it
                    // (and be overwritten on the next update). Deleting the whole citation stays possible.
                    control.cannotEdit = true;
                    control.cannotDelete = false;
                    control.getRange("After").select();
                    return context.sync();
                }).then(function () {
                    if (pagesInput) {
                        pagesInput.value = "";
                    }
                    showStatus("success", "Eingefügt: " + text);
                });
            })
            .catch(fail);
    }

    /** Updates all citations (current style, current data) and the bibliography, if present. */
    function refreshDocument(insertBibliography) {
        if (!requireWord()) {
            return;
        }
        showStatus("info", "Dokument wird aktualisiert …");
        Word.run(function (context) {
            var controls = context.document.contentControls;
            controls.load("items/tag,items/text,items/cannotEdit");
            return context.sync().then(function () {
                var cites = [];
                var bibs = [];
                controls.items.forEach(function (control) {
                    var parsed = parseCiteTag(control.tag);
                    if (parsed) {
                        cites.push({ control: control, referenceId: parsed.referenceId, pages: parsed.pages });
                    } else if (control.tag === TAG_BIB) {
                        bibs.push(control);
                    }
                });
                var citationRequest = cites.map(function (c) { return { referenceId: c.referenceId, pages: c.pages }; });
                var ids = cites.map(function (c) { return c.referenceId; })
                    .filter(function (id, i, all) { return all.indexOf(id) === i; });
                var needBibliography = insertBibliography || bibs.length > 0;

                return Promise.all([
                    cites.length ? inTextCitations(citationRequest) : Promise.resolve([]),
                    needBibliography ? bibliographyHtml(ids) : Promise.resolve(null)
                ]).then(function (results) {
                    var texts = results[0];
                    var html = results[1];
                    var missing = 0;
                    var rescued = 0;
                    var skipped = [];

                    // Never overwrite text the user typed into a citation: move it out of the control
                    // first, or leave the citation untouched if that is not possible.
                    cites.forEach(function (c, i) {
                        if (!texts[i]) {
                            missing++;
                            return;
                        }
                        var current = c.control.text || "";
                        var parts = normalizeText(current) === "" ? { before: "", after: "" } : splitCitation(current);
                        if (!parts) {
                            skipped.push(c.control);
                            return;
                        }
                        if (parts.before || parts.after) {
                            var whole = c.control.getRange("Whole");
                            if (parts.before) {
                                whole.insertText(parts.before, "Before");
                            }
                            if (parts.after) {
                                whole.insertText(parts.after, "After");
                            }
                            rescued++;
                        }
                        c.control.cannotEdit = false;
                        c.control.insertText(texts[i], "Replace");
                        c.control.cannotEdit = true;
                    });

                    var storedBib = inWord ? Office.context.document.settings.get(SETTING_BIB_TEXT) : null;
                    var writtenBibs = [];
                    var bibSkipped = 0;
                    if (html !== null) {
                        if (bibs.length === 0) {
                            var paragraph = context.document.getSelection().paragraphs.getLast()
                                .insertParagraph("", "After");
                            var control = paragraph.insertContentControl();
                            control.tag = TAG_BIB;
                            control.title = "Literaturverzeichnis · CiteOlivia";
                            control.cannotDelete = false;
                            // Empty paragraph after the bibliography, so that writing on below it never
                            // happens inside the (locked) bibliography.
                            control.insertParagraph("", "After");
                            control.insertHtml(html, "Replace");
                            control.cannotEdit = true;
                            writtenBibs.push(control);
                        } else {
                            bibs.forEach(function (bib) {
                                // Unchanged since the add-in wrote it? Otherwise own text was typed into it.
                                var unchanged = storedBib != null
                                    ? normalizeText(bib.text) === storedBib
                                    : bib.cannotEdit === true;
                                if (!unchanged) {
                                    bibSkipped++;
                                    skipped.push(bib);
                                    return;
                                }
                                bib.cannotEdit = false;
                                bib.insertHtml(html, "Replace");
                                bib.cannotEdit = true;
                                writtenBibs.push(bib);
                            });
                        }
                    }
                    writtenBibs.forEach(function (bib) { bib.load("text"); });
                    if (skipped.length > 0) {
                        skipped[0].select(); // show the user where
                    }
                    return context.sync().then(function () {
                        if (writtenBibs.length > 0 && inWord) {
                            var settings = Office.context.document.settings;
                            settings.set(SETTING_BIB_TEXT, normalizeText(writtenBibs[0].text));
                            settings.saveAsync();
                        }
                        var updated = cites.length - missing - (skipped.length - bibSkipped);
                        var message = plural(updated, "Zitat", "Zitate") + " aktualisiert";
                        if (writtenBibs.length > 0) {
                            message += ", Literaturverzeichnis mit " + plural(ids.length, "Titel", "Titeln");
                        }
                        message += ".";
                        var problems = [];
                        if (rescued > 0) {
                            problems.push(plural(rescued, "Zitat enthielt", "Zitate enthielten")
                                + " eigenen Text. Er steht jetzt direkt neben dem Zitat, bitte kurz prüfen.");
                        }
                        if (skipped.length - bibSkipped > 0) {
                            problems.push(plural(skipped.length - bibSkipped, "Zitat wurde", "Zitate wurden")
                                + " nicht aktualisiert, weil darin eigener Text steht. Nimm den Text aus dem Rahmen"
                                + " „Zitat · CiteOlivia“ heraus und aktualisiere erneut.");
                        }
                        if (bibSkipped > 0) {
                            problems.push("Das Literaturverzeichnis wurde nicht ersetzt, weil darin eigener Text stehen könnte."
                                + " Verschiebe eigenen Text heraus, lösche das Verzeichnis (Rahmen anklicken, Entf)"
                                + " und füge es neu ein.");
                        }
                        if (skipped.length > 0) {
                            problems.push("Die Stelle ist markiert.");
                        }
                        if (missing > 0) {
                            problems.push(plural(missing, "Zitat verweist", "Zitate verweisen")
                                + " auf Titel, die es in diesem Projekt nicht gibt.");
                        }
                        if (problems.length > 0) {
                            showStatus(skipped.length > 0 || missing > 0 ? "error" : "info", message + " " + problems.join(" "));
                        } else {
                            showStatus("success", message);
                        }
                    });
                });
            });
        }).catch(fail);
    }

    // ---------- project of the document ----------

    function loadPanel(id) {
        clearStatus();
        var panel = document.getElementById("panel");
        if (!id) {
            panel.innerHTML = "";
            return;
        }
        htmx.ajax("GET", base + "/projects/" + encodeURIComponent(id) + "/panel", { target: "#panel", swap: "innerHTML" });
    }

    function rememberProject(id) {
        if (!inWord) {
            return;
        }
        var settings = Office.context.document.settings;
        if (id) {
            settings.set(SETTING_PROJECT, id);
        } else {
            settings.remove(SETTING_PROJECT);
        }
        settings.saveAsync();
    }

    function initProject() {
        var select = document.getElementById("project");
        if (!select) {
            return;
        }
        var saved = inWord ? Office.context.document.settings.get(SETTING_PROJECT) : null;
        var savedId = saved == null ? "" : String(saved).replace(/[^0-9]/g, "");
        var noAccess = document.getElementById("no-access");
        if (savedId) {
            if (select.querySelector('option[value="' + savedId + '"]')) {
                select.value = savedId;
            } else if (noAccess) {
                // The document (possibly shared) belongs to a project this user cannot access. Never pick
                // another project automatically: that would relink the document for all co-authors.
                noAccess.classList.remove("hidden");
            }
        } else if (select.options.length === 2) {
            select.selectedIndex = 1; // not linked yet and only one project: take it
            rememberProject(select.value);
        }
        select.addEventListener("change", function () {
            // Explicit choice: (re)link the document.
            if (noAccess) {
                noAccess.classList.add("hidden");
            }
            rememberProject(select.value);
            loadPanel(select.value);
        });
        if (select.value) {
            loadPanel(select.value);
        }
    }

    // ---------- wiring ----------

    document.addEventListener("click", function (event) {
        var button = event.target.closest("[data-action]");
        if (!button) {
            return;
        }
        var action = button.getAttribute("data-action");
        if (action === "cite") {
            insertCitation(Number(button.getAttribute("data-reference-id")));
        } else if (action === "bibliography") {
            refreshDocument(true);
        } else if (action === "refresh") {
            refreshDocument(false);
        }
    });

    // After a style change the server marks the new panel; then update the document.
    document.body.addEventListener("htmx:afterSwap", function () {
        var marker = document.getElementById("style-changed");
        if (marker) {
            marker.remove(); // handle once, not again on the next search
            if (inWord) {
                refreshDocument(false);
            }
        }
    });

    // htmx requests of the panel: 401 is handled by the server (HX-Redirect to the login),
    // 403 means missing project rights.
    document.body.addEventListener("htmx:responseError", function (event) {
        var xhr = event.detail.xhr;
        if (!xhr || xhr.status !== 403) {
            return;
        }
        var detail = event.detail;
        var path = (detail.requestConfig && detail.requestConfig.path)
            || (detail.pathInfo && detail.pathInfo.requestPath) || "";
        if (/\/style$/.test(path)) {
            showStatus("error", READ_ONLY);
            var id = projectId();
            if (id) {
                // Restore the select to the project's actual style.
                htmx.ajax("GET", base + "/projects/" + encodeURIComponent(id) + "/panel", { target: "#panel", swap: "innerHTML" })
                    .then(function () { showStatus("error", READ_ONLY); });
            }
        } else {
            showStatus("error", NO_ACCESS);
        }
    });

    function start(info) {
        inWord = !!(info && info.host === Office.HostType.Word);
        if (!inWord) {
            var warning = document.getElementById("no-word");
            if (warning) {
                warning.classList.remove("hidden");
            }
        }
        initProject();
    }

    if (window.Office && Office.onReady) {
        Office.onReady(start);
    } else {
        start(null);
    }
})();
