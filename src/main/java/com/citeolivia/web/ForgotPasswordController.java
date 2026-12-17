package com.citeolivia.web;

import com.citeolivia.user.PasswordResetService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** "Forgot password" (P8) – only when e-mail is configured. Same answer for every address. */
@Controller
class ForgotPasswordController {

    private final PasswordResetService resets;

    ForgotPasswordController(PasswordResetService resets) {
        this.resets = resets;
    }

    @GetMapping("/forgot-password")
    String form() {
        requireAvailable();
        return "auth/forgot-password";
    }

    @PostMapping("/forgot-password")
    String request(@RequestParam(defaultValue = "") String email, HttpServletRequest request) {
        requireAvailable();
        String prefix = ServletUriComponentsBuilder.fromContextPath(request)
                .path("/reset-password/")
                .toUriString();
        resets.requestReset(email, prefix);
        return "redirect:/forgot-password?sent";
    }

    private void requireAvailable() {
        if (!resets.isAvailable()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
    }
}
