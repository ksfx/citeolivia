package com.citeolivia.web;

import com.citeolivia.library.AccountExportService;
import com.citeolivia.user.AccountException;
import com.citeolivia.user.AccountService;
import com.citeolivia.user.BillingService;
import com.citeolivia.user.WithdrawalService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Account page (P1): name, password, e-mail, export, deletion. */
@Controller
@RequestMapping("/account")
class AccountController {

    private final AccountService accounts;
    private final AccountExportService exports;
    private final WithdrawalService withdrawals;
    private final BillingService billing;
    private final LegalInfo legal;

    AccountController(
            AccountService accounts,
            AccountExportService exports,
            WithdrawalService withdrawals,
            BillingService billing,
            LegalInfo legal) {
        this.billing = billing;
        this.legal = legal;
        this.accounts = accounts;
        this.exports = exports;
        this.withdrawals = withdrawals;
    }

    @GetMapping
    String index(Model model) {
        model.addAttribute("profile", accounts.profile());
        model.addAttribute("blockers", accounts.deletionBlockers());
        model.addAttribute("withdrawalAvailable", withdrawals.isAvailable());
        model.addAttribute("withdrawal", withdrawals.current().orElse(null));
        return "account/index";
    }

    @PostMapping("/name")
    String name(@RequestParam String displayName, RedirectAttributes redirect) {
        return run(redirect, "name", "Name gespeichert.", () -> accounts.changeDisplayName(displayName));
    }

    @PostMapping("/password")
    String password(
            @RequestParam String currentPassword,
            @RequestParam String newPassword,
            @RequestParam String newPasswordConfirm,
            HttpSession session,
            RedirectAttributes redirect) {
        if (!newPassword.equals(newPasswordConfirm)) {
            return fail(redirect, "password", "Die neuen Passwörter stimmen nicht überein.");
        }
        return run(
                redirect,
                "password",
                "Passwort geändert. Auf anderen Geräten und in Word wurdest du abgemeldet.",
                () -> accounts.changePassword(currentPassword, newPassword, session.getId()));
    }

    @PostMapping("/email")
    String email(
            @RequestParam String password,
            @RequestParam String newEmail,
            HttpServletRequest request,
            RedirectAttributes redirect) {
        try {
            accounts.changeEmail(password, newEmail);
        } catch (AccountException e) {
            return fail(redirect, "email", e.getMessage());
        }
        logout(request);
        return "redirect:/login?emailChanged";
    }

    @PostMapping("/statistics")
    String statistics(@RequestParam(defaultValue = "false") boolean optOut, RedirectAttributes redirect) {
        return run(
                redirect,
                "statistics",
                optOut
                        ? "Erledigt: Deine Nutzung wird nicht mehr statistisch erfasst, bisherige Einträge sind gelöscht."
                        : "Danke! Deine Nutzung fließt wieder in die Nutzungsstatistik ein.",
                () -> accounts.setMetricsOptOut(optOut));
    }

    /** Electronic withdrawal: "Vertrag widerrufen" → "Widerruf bestätigen" (AGB annex). */
    /** The contract ends: the account is locked and the user is logged out. */
    @PostMapping("/withdrawal")
    String withdraw(HttpServletRequest request, RedirectAttributes redirect) {
        try {
            withdrawals.declare();
        } catch (AccountException e) {
            redirect.addFlashAttribute("accountError", e.getMessage());
            redirect.addFlashAttribute("section", "withdrawal");
            return "redirect:/account#withdrawal";
        }
        logout(request);
        return "redirect:/login?withdrawn";
    }

    /** "zahlungspflichtig bestellen": hands over to the payment provider (P9). */
    @PostMapping("/order")
    String order(HttpServletRequest request, RedirectAttributes redirect) {
        if (!legal.isLive()) {
            return fail(redirect, "plan", "Die Bestellung ist gerade nicht möglich.");
        }
        try {
            java.net.URI returnUrl = ServletUriComponentsBuilder.fromContextPath(request)
                    .path("/account")
                    .query("ordered")
                    .fragment("plan")
                    .build()
                    .toUri();
            return "redirect:" + billing.startCheckout(returnUrl);
        } catch (AccountException e) {
            return fail(redirect, "plan", e.getMessage());
        }
    }

    @GetMapping("/export.zip")
    void export(HttpServletResponse response) throws IOException {
        response.setContentType("application/zip");
        response.setHeader(
                HttpHeaders.CONTENT_DISPOSITION,
                ContentDisposition.attachment()
                        .filename("citeolivia-export-" + LocalDate.now() + ".zip", StandardCharsets.UTF_8)
                        .build()
                        .toString());
        exports.writeZip(response.getOutputStream());
    }

    @PostMapping("/delete")
    String delete(
            @RequestParam String password,
            @RequestParam(defaultValue = "false") boolean confirm,
            HttpServletRequest request,
            RedirectAttributes redirect) {
        if (!confirm) {
            return fail(redirect, "delete", "Bitte bestätige, dass dein Konto endgültig gelöscht werden soll.");
        }
        try {
            accounts.deleteAccount(password);
        } catch (AccountException e) {
            return fail(redirect, "delete", e.getMessage());
        }
        logout(request);
        return "redirect:/login?accountDeleted";
    }

    private static String run(RedirectAttributes redirect, String section, String success, Runnable action) {
        try {
            action.run();
        } catch (AccountException e) {
            return fail(redirect, section, e.getMessage());
        }
        redirect.addFlashAttribute("message", success);
        redirect.addFlashAttribute("section", section);
        return "redirect:/account#" + section;
    }

    private static String fail(RedirectAttributes redirect, String section, String message) {
        redirect.addFlashAttribute("accountError", message);
        redirect.addFlashAttribute("section", section);
        return "redirect:/account#" + section;
    }

    private static void logout(HttpServletRequest request) {
        SecurityContextHolder.clearContext();
        HttpSession session = request.getSession(false);
        if (session != null) {
            session.invalidate();
        }
    }
}
