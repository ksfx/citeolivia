package com.citeolivia.web;

import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** {@code legal} and {@code legalLive} for every page (footer, login, registration, Word task pane). */
@ControllerAdvice
class LegalModelAdvice {

    private final LegalInfo legal;

    LegalModelAdvice(LegalInfo legal) {
        this.legal = legal;
    }

    @ModelAttribute
    void legal(Model model) {
        model.addAttribute("legal", legal);
        model.addAttribute("legalLive", legal.isLive());
    }
}
