package com.citeolivia.user;

/**
 * @param course course code of a pilot (optional, from /register?kurs=...)
 * @param termsVersion version of the terms shown at registration (null while the legal pages are off)
 */
public record RegistrationCommand(
        String email, String displayName, String rawPassword, String course, String termsVersion) {

    public RegistrationCommand(String email, String displayName, String rawPassword) {
        this(email, displayName, rawPassword, null, null);
    }
}
