package com.citeolivia.web;

import com.citeolivia.security.ProjectAccess;
import com.citeolivia.user.BillingService;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** {@code billingStatus} for the banner in the layout – only while billing (P9) is switched on. */
@ControllerAdvice
class BillingModelAdvice {

    private final BillingService billing;

    BillingModelAdvice(BillingService billing) {
        this.billing = billing;
    }

    @ModelAttribute
    void billing(Model model) {
        if (billing.isEnabled() && ProjectAccess.currentUserId() != null) {
            model.addAttribute("billingStatus", billing.currentStatus());
        }
    }
}
