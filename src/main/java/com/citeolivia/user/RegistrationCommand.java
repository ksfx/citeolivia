package com.citeolivia.user;

/** @param course course code of a pilot (optional, from /register?kurs=...) */
public record RegistrationCommand(String email, String displayName, String rawPassword, String course) {

    public RegistrationCommand(String email, String displayName, String rawPassword) {
        this(email, displayName, rawPassword, null);
    }
}
