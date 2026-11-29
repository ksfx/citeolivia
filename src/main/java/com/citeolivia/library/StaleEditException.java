package com.citeolivia.library;

/**
 * Somebody else saved the same element in the meantime; the own changes were not saved. The message
 * is user-facing and names the other member.
 */
public class StaleEditException extends RuntimeException {

    public StaleEditException(String what, String byName) {
        super(
                what + " wurde inzwischen von " + (byName == null ? "einem anderen Mitglied" : byName)
                        + " geändert. Deine Änderungen wurden nicht gespeichert – bitte lade die Seite neu und übernimm sie erneut.");
    }
}
