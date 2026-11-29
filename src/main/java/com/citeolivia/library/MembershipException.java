package com.citeolivia.library;

/** A membership change is not allowed (e.g. removing the last owner). Message is user-facing. */
public class MembershipException extends RuntimeException {

    public MembershipException(String message) {
        super(message);
    }
}
