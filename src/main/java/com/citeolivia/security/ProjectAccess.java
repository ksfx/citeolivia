package com.citeolivia.security;

import java.util.Optional;
import java.util.Set;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/**
 * Authorization for the literature management, used in {@code @PreAuthorize} expressions on service
 * methods. Access to a project is decided by the membership in {@code project_member}:
 *
 * <ul>
 *   <li>{@link #READ}: every member (OWNER, EDITOR, READER)
 *   <li>{@link #EDIT}: OWNER and EDITOR
 *   <li>{@link #MANAGE}: OWNER only (members, invitations, renaming, deleting)
 * </ul>
 */
@Component("projectAccess")
public class ProjectAccess {

    /** Reading a project: service methods with a {@code projectId} parameter. */
    public static final String READ = "hasAuthority('library:use') and @projectAccess.canRead(#projectId)";

    /** Changing project content (references, knowledge, outline, PDFs, citation style). */
    public static final String EDIT = "hasAuthority('library:use') and @projectAccess.canEdit(#projectId)";

    /** Managing the project itself: members, invitations, name, deletion. */
    public static final String MANAGE = "hasAuthority('library:use') and @projectAccess.canManage(#projectId)";

    /** Creating content outside a project (new project) – only for that user and not in read-only mode. */
    public static final String CURRENT_USER_WRITE =
            "hasAuthority('library:use') and @projectAccess.isCurrentUser(#userId) and @projectAccess.canWrite()";

    /** Methods acting for a user given as {@code userId} parameter – only for that user themselves. */
    public static final String CURRENT_USER = "hasAuthority('library:use') and @projectAccess.isCurrentUser(#userId)";

    private static final Set<String> EDIT_ROLES = Set.of("OWNER", "EDITOR");

    private final JdbcClient jdbc;
    private final ObjectProvider<ReadOnlyPolicy> readOnly;

    ProjectAccess(JdbcClient jdbc, ObjectProvider<ReadOnlyPolicy> readOnly) {
        this.jdbc = jdbc;
        this.readOnly = readOnly;
    }

    /**
     * Whether the current user may change content at all. False in read-only mode (P9: trial ended without
     * paid plan) – reading, exporting, managing members, deleting own projects and the account stay possible.
     */
    public boolean canWrite() {
        Long userId = currentUserId();
        if (userId == null) {
            return false;
        }
        ReadOnlyPolicy policy = readOnly.getIfAvailable();
        return policy == null || !policy.isReadOnly(userId);
    }

    public boolean canRead(Long projectId) {
        return role(projectId).isPresent();
    }

    public boolean canEdit(Long projectId) {
        return role(projectId).filter(EDIT_ROLES::contains).isPresent() && canWrite();
    }

    public boolean canManage(Long projectId) {
        return role(projectId).filter("OWNER"::equals).isPresent();
    }

    public boolean isCurrentUser(Long userId) {
        Long current = currentUserId();
        return current != null && current.equals(userId);
    }

    /** Role of the current user in the project (OWNER, EDITOR, READER), empty if not a member. */
    public Optional<String> role(Long projectId) {
        Long userId = currentUserId();
        if (projectId == null || userId == null) {
            return Optional.empty();
        }
        return jdbc.sql("SELECT role FROM project_member WHERE project_id = :projectId AND user_id = :userId")
                .param("projectId", projectId)
                .param("userId", userId)
                .query(String.class)
                .optional();
    }

    /** Id of the authenticated user, or {@code null}. */
    public static Long currentUserId() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof CurrentUser user) {
            return user.userId();
        }
        return null;
    }

    /** Id of the authenticated user; for use inside already authorized service methods. */
    public static long requireCurrentUserId() {
        Long id = currentUserId();
        if (id == null) {
            throw new AccessDeniedException("Not authenticated");
        }
        return id;
    }
}
