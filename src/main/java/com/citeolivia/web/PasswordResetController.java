package com.citeolivia.web;

import com.citeolivia.user.AccountException;
import com.citeolivia.user.AccountService;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/** Setting a new password with a one-time link (from an admin, later also by e-mail). No login needed. */
@Controller
class PasswordResetController {

    private final AccountService accounts;

    PasswordResetController(AccountService accounts) {
        this.accounts = accounts;
    }

    @GetMapping("/reset-password/{token}")
    String form(@PathVariable String token, Model model) {
        model.addAttribute("token", token);
        model.addAttribute("valid", accounts.isResetLinkValid(token));
        return "auth/reset-password";
    }

    @PostMapping("/reset-password/{token}")
    String reset(
            @PathVariable String token,
            @RequestParam String newPassword,
            @RequestParam String newPasswordConfirm,
            Model model) {
        model.addAttribute("token", token);
        model.addAttribute("valid", true);
        if (!newPassword.equals(newPasswordConfirm)) {
            model.addAttribute("error", "Die Passwörter stimmen nicht überein.");
            return "auth/reset-password";
        }
        try {
            accounts.resetPassword(token, newPassword);
        } catch (AccountException e) {
            model.addAttribute("error", e.getMessage());
            model.addAttribute("valid", accounts.isResetLinkValid(token));
            return "auth/reset-password";
        }
        return "redirect:/login?passwordReset";
    }
}
