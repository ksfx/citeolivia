package com.citeolivia.security;

/**
 * Decides whether a user may only read and export (P9: trial ended, no paid plan). Implemented by the
 * billing in the domain layer; without an implementation nobody is restricted.
 */
public interface ReadOnlyPolicy {

    boolean isReadOnly(long userId);
}
