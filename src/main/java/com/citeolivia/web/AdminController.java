package com.citeolivia.web;

import com.citeolivia.user.AccountException;
import com.citeolivia.user.UserAdminService;
import com.citeolivia.user.UserService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** User administration. Access is enforced by method security in the services. */
@Controller
class AdminController {

    private final UserService userService;
    private final UserAdminService admin;

    AdminController(UserService userService, UserAdminService admin) {
        this.userService = userService;
        this.admin = admin;
    }

    @GetMapping("/admin/users")
    String users(Model model) {
        model.addAttribute("users", userService.listUsers());
        return "admin/users";
    }

    /** One-time link (24 h) to set a new password; shown once, handed over by the admin. */
    @PostMapping("/admin/users/{userId}/reset-link")
    String resetLink(@PathVariable Long userId, HttpServletRequest request, RedirectAttributes redirect) {
        try {
            String token = admin.createResetToken(userId);
            redirect.addFlashAttribute(
                    "resetLink",
                    ServletUriComponentsBuilder.fromContextPath(request)
                            .path("/reset-password/{t}")
                            .buildAndExpand(token)
                            .toUriString());
            redirect.addFlashAttribute("resetUserId", userId);
        } catch (AccountException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/users";
    }

    @PostMapping("/admin/users/{userId}/enabled")
    String enabled(@PathVariable Long userId, @RequestParam boolean enabled, RedirectAttributes redirect) {
        try {
            admin.setEnabled(userId, enabled);
            redirect.addFlashAttribute(
                    "message", enabled ? "Benutzer entsperrt." : "Benutzer gesperrt und abgemeldet.");
        } catch (AccountException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/admin/users";
    }
}
