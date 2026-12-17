package com.citeolivia.web;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/**
 * Public help and support page (P10: support URL of the Word add-in manifest and the AppSource listing).
 * Always available; the contact address comes from {@code citeolivia.operator.email} and is only shown
 * once it is set.
 */
@Controller
class SupportController {

    @GetMapping("/support")
    String support() {
        return "support/index";
    }
}
