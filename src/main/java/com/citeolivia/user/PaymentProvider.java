package com.citeolivia.user;

import java.net.URI;

/**
 * Connection to a payment provider (P9, decision E5 still open – no provider is connected). An adapter
 * implements this interface as a Spring bean, starts the provider's checkout and, after verifying the
 * provider's webhook signature, reports the result through {@link BillingService#activate} and {@link
 * BillingService#cancel}. Without such a bean nobody can order and nobody is restricted.
 */
public interface PaymentProvider {

    /** Short technical name, stored with each subscription (e.g. "stripe"). */
    String name();

    /** Whether the provider is configured (keys present) and orders can be taken. */
    boolean isAvailable();

    /**
     * Starts the checkout for the paid plan and returns the provider page the user is sent to.
     *
     * @param returnUrl page the provider sends the user back to after paying or cancelling
     */
    URI startCheckout(Checkout checkout);

    record Checkout(long userId, String email, String planLabel, URI returnUrl) {}
}
