package com.citeolivia.web;

import com.citeolivia.library.MembershipException;
import com.citeolivia.library.MembershipService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/**
 * Invitation links. Requires a login: anonymous visitors are sent to the login page and come back here
 * afterwards (also after registering first).
 */
@Controller
class InviteController {

    private final MembershipService memberships;

    InviteController(MembershipService memberships) {
        this.memberships = memberships;
    }

    @GetMapping("/invite/{token}")
    String show(@PathVariable String token, Model model) {
        var preview = memberships.preview(token);
        if (preview.isPresent() && preview.get().alreadyMember()) {
            return "redirect:/projects/" + preview.get().projectId() + "/references";
        }
        model.addAttribute("invite", preview.orElse(null));
        model.addAttribute("token", token);
        return "projects/invite";
    }

    @PostMapping("/invite/{token}")
    String accept(@PathVariable String token, RedirectAttributes redirect) {
        try {
            long projectId = memberships.accept(token);
            redirect.addFlashAttribute("message", "Willkommen im Projekt!");
            return "redirect:/projects/" + projectId + "/references";
        } catch (MembershipException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return "redirect:/invite/" + token;
        }
    }
}
