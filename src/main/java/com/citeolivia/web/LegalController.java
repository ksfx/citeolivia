package com.citeolivia.web;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.server.ResponseStatusException;

/** Imprint, privacy policy and terms (P2). Public, but only served when all operator details are set. */
@Controller
class LegalController {

    private final LegalInfo legal;

    LegalController(LegalInfo legal) {
        this.legal = legal;
    }

    @GetMapping("/impressum")
    String imprint() {
        return page("legal/impressum");
    }

    @GetMapping("/datenschutz")
    String privacy() {
        return page("legal/datenschutz");
    }

    @GetMapping("/agb")
    String terms() {
        return page("legal/agb");
    }

    @GetMapping("/widerruf")
    String withdrawal() {
        return page("legal/widerruf");
    }

    private String page(String view) {
        if (!legal.isLive()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return view;
    }
}
