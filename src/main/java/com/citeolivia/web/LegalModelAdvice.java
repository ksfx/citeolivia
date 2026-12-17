package com.citeolivia.web;

import com.citeolivia.user.Mailer;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** {@code legal} and {@code legalLive} for every page (footer, login, registration, Word task pane). */
@ControllerAdvice
class LegalModelAdvice {

    private final LegalInfo legal;
    private final Mailer mailer;

    LegalModelAdvice(LegalInfo legal, Mailer mailer) {
        this.legal = legal;
        this.mailer = mailer;
    }

    @ModelAttribute
    void legal(Model model) {
        model.addAttribute("legal", legal);
        model.addAttribute("legalLive", legal.isLive());
        model.addAttribute("mailEnabled", mailer.isEnabled());
    }
}
