package com.citeolivia.web;

import com.citeolivia.library.Project;
import com.citeolivia.library.ProjectService;
import com.citeolivia.library.map.LiteratureMapService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Literature map (Litmaps-like): server-rendered SVG, loaded via htmx. */
@Controller
@RequestMapping("/projects/{projectId}/map")
class MapController {

    private final ProjectService projects;
    private final LiteratureMapService maps;

    MapController(ProjectService projects, LiteratureMapService maps) {
        this.projects = projects;
        this.maps = maps;
    }

    @ModelAttribute("project")
    Project project(@PathVariable Long projectId) {
        return projects.get(projectId);
    }

    @GetMapping
    String index() {
        return "map/index";
    }

    /** htmx: the map itself (may take a few seconds on first load because of OpenAlex). */
    @GetMapping("/content")
    String content(@PathVariable Long projectId, Model model) {
        model.addAttribute("map", maps.map(projectId));
        return "map/index :: content";
    }

    @PostMapping("/adopt")
    String adopt(@PathVariable Long projectId, @RequestParam String doi, RedirectAttributes redirect) {
        LiteratureMapService.Adoption result = maps.adopt(projectId, doi);
        switch (result.status()) {
            case CREATED -> {
                redirect.addFlashAttribute("message", "„" + result.title() + "“ wurde ins Projekt übernommen.");
                redirect.addFlashAttribute("adoptedId", result.referenceId());
            }
            case DUPLICATE -> redirect.addFlashAttribute("error", "„" + result.title() + "“ ist schon im Projekt.");
            case NOT_FOUND ->
                redirect.addFlashAttribute(
                        "error",
                        "Zu dieser DOI wurden keine bibliografischen Angaben gefunden. Bitte manuell erfassen.");
        }
        return "redirect:/projects/" + projectId + "/map";
    }
}
