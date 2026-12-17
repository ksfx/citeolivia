package com.citeolivia.web;

import com.citeolivia.library.ProjectRole;
import com.citeolivia.security.ProjectAccess;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.servlet.HandlerMapping;

/**
 * Role of the current user on project pages ({@code /projects/{projectId}/...}) for the templates:
 * {@code role}, {@code canEdit}, {@code canManage}. Only for showing or hiding controls – the services
 * enforce the permissions themselves.
 */
@ControllerAdvice(
        assignableTypes = {
            ProjectController.class,
            ReferenceController.class,
            KnowledgeController.class,
            CategoryController.class,
            BibliographyController.class,
            AttachmentController.class,
            MembersController.class,
            MapController.class,
            MatrixController.class
        })
class ProjectRoleAdvice {

    private final ProjectAccess access;

    ProjectRoleAdvice(ProjectAccess access) {
        this.access = access;
    }

    @ModelAttribute
    void role(HttpServletRequest request, Model model) {
        Object vars = request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (!(vars instanceof Map<?, ?> map) || !(map.get("projectId") instanceof String id)) {
            return;
        }
        Long projectId;
        try {
            projectId = Long.valueOf(id);
        } catch (NumberFormatException e) {
            return;
        }
        ProjectRole role = access.role(projectId).map(ProjectRole::valueOf).orElse(null);
        model.addAttribute("role", role);
        model.addAttribute("canEdit", role != null && role.canEdit() && access.canWrite());
        model.addAttribute("canManage", role == ProjectRole.OWNER);
    }
}
