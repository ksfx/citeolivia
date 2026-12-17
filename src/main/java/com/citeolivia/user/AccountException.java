package com.citeolivia.user;

/** An account change is not possible. The message is user-facing (German). */
public class AccountException extends RuntimeException {

    public AccountException(String message) {
        super(message);
    }
}
