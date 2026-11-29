package com.citeolivia.library;

/** Role of a member in a project. */
public enum ProjectRole {
    OWNER("Eigentümer", "verwaltet Mitglieder und Projekt, bearbeitet alles"),
    EDITOR("Bearbeiten", "bearbeitet Titel, Wissen, Gliederung und PDFs"),
    READER("Lesen", "sieht alles und kann exportieren und zitieren");

    private final String label;
    private final String description;

    ProjectRole(String label, String description) {
        this.label = label;
        this.description = description;
    }

    public String getLabel() {
        return label;
    }

    public String getDescription() {
        return description;
    }

    public boolean canEdit() {
        return this != READER;
    }
}
