package com.citeolivia.web;

import com.citeolivia.library.MembershipException;
import com.citeolivia.library.MembershipService;
import com.citeolivia.library.Project;
import com.citeolivia.library.ProjectRole;
import com.citeolivia.library.ProjectService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

/** Members of a project and invitation links. */
@Controller
@RequestMapping("/projects/{projectId}/members")
class MembersController {

    private final ProjectService projects;
    private final MembershipService memberships;

    MembersController(ProjectService projects, MembershipService memberships) {
        this.projects = projects;
        this.memberships = memberships;
    }

    @ModelAttribute("project")
    Project project(@PathVariable Long projectId) {
        return projects.get(projectId);
    }

    @GetMapping
    String index(@PathVariable Long projectId, Model model) {
        model.addAttribute("members", memberships.members(projectId));
        model.addAttribute("roles", ProjectRole.values());
        if (Boolean.TRUE.equals(model.getAttribute("canManage"))) {
            model.addAttribute("invitations", memberships.invitations(projectId));
        }
        return "projects/members";
    }

    @PostMapping("/invitations")
    String invite(
            @PathVariable Long projectId,
            @RequestParam ProjectRole role,
            @RequestParam(defaultValue = "7") int days,
            HttpServletRequest request,
            RedirectAttributes redirect) {
        try {
            String token = memberships.createInvitation(projectId, role, days);
            String url = ServletUriComponentsBuilder.fromContextPath(request)
                    .path("/invite/{token}")
                    .buildAndExpand(token)
                    .toUriString();
            redirect.addFlashAttribute("inviteUrl", url);
            redirect.addFlashAttribute("inviteRole", role);
        } catch (MembershipException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/projects/" + projectId + "/members";
    }

    @PostMapping("/invitations/{invitationId}/revoke")
    String revoke(@PathVariable Long projectId, @PathVariable Long invitationId, RedirectAttributes redirect) {
        memberships.revokeInvitation(projectId, invitationId);
        redirect.addFlashAttribute("message", "Der Einladungslink ist nicht mehr gültig.");
        return "redirect:/projects/" + projectId + "/members";
    }

    @PostMapping("/{userId}/role")
    String changeRole(
            @PathVariable Long projectId,
            @PathVariable Long userId,
            @RequestParam ProjectRole role,
            RedirectAttributes redirect) {
        try {
            memberships.changeRole(projectId, userId, role);
            redirect.addFlashAttribute("message", "Rolle geändert.");
        } catch (MembershipException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/projects/" + projectId + "/members";
    }

    @PostMapping("/{userId}/remove")
    ResponseEntity<Void> remove(
            @PathVariable Long projectId,
            @PathVariable Long userId,
            @RequestHeader(value = Htmx.REQUEST_HEADER, required = false) String htmx,
            RedirectAttributes redirect) {
        try {
            memberships.remove(projectId, userId);
            redirect.addFlashAttribute("message", "Mitglied entfernt.");
        } catch (MembershipException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return Htmx.redirect(htmx != null, "/projects/" + projectId + "/members");
    }

    @PostMapping("/leave")
    ResponseEntity<Void> leave(
            @PathVariable Long projectId,
            @RequestHeader(value = Htmx.REQUEST_HEADER, required = false) String htmx,
            RedirectAttributes redirect) {
        try {
            memberships.leave(projectId);
            return Htmx.redirect(htmx != null, "/dashboard");
        } catch (MembershipException e) {
            redirect.addFlashAttribute("error", e.getMessage());
            return Htmx.redirect(htmx != null, "/projects/" + projectId + "/members");
        }
    }
}
