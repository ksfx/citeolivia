package com.citeolivia.security;

import org.springframework.security.core.AuthenticationException;

/** Too many failed attempts for this address or IP – the login is refused without checking the password. */
public class LoginBlockedException extends AuthenticationException {

    public LoginBlockedException() {
        super("Too many failed login attempts");
    }
}
