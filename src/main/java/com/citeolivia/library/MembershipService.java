package com.citeolivia.library;

import com.citeolivia.security.ProjectAccess;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Members of shared projects and invitation links. A project always keeps at least one owner.
 *
 * <p>Invitation links contain a random 256-bit token; only its SHA-256 hash is stored, so the link
 * can be shown only once. A link can be used by several people until it expires or is revoked.
 */
@Service
public class MembershipService {

    static final int MAX_INVITATION_DAYS = 30;
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;

    MembershipService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** What an invitation link leads to – shown to the invitee before joining. */
    public record InvitationPreview(Long projectId, String projectName, ProjectRole role, boolean alreadyMember) {}

    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public List<ProjectMember> members(Long projectId) {
        long me = ProjectAccess.requireCurrentUserId();
        return jdbc.sql("""
                        SELECT m.user_id, u.display_name, m.role, m.joined_at FROM project_member m
                        JOIN app_user u ON u.id = m.user_id
                        WHERE m.project_id = :p
                        ORDER BY CASE m.role WHEN 'OWNER' THEN 0 WHEN 'EDITOR' THEN 1 ELSE 2 END, lower(u.display_name)
                        """)
                .param("p", projectId)
                .query((rs, n) -> new ProjectMember(
                        rs.getLong(1),
                        rs.getString(2),
                        ProjectRole.valueOf(rs.getString(3)),
                        rs.getTimestamp(4).toInstant(),
                        rs.getLong(1) == me))
                .list();
    }

    @PreAuthorize(ProjectAccess.MANAGE)
    @Transactional
    public void changeRole(Long projectId, Long userId, ProjectRole role) {
        ProjectRole current = roleOf(projectId, userId).orElseThrow(() -> new NotFoundException("Mitglied"));
        if (current == ProjectRole.OWNER && role != ProjectRole.OWNER) {
            requireAnotherOwner(projectId, "Das Projekt braucht mindestens einen Eigentümer.");
        }
        jdbc.sql("UPDATE project_member SET role = :r WHERE project_id = :p AND user_id = :u")
                .param("r", role.name())
                .param("p", projectId)
                .param("u", userId)
                .update();
    }

    @PreAuthorize(ProjectAccess.MANAGE)
    @Transactional
    public void remove(Long projectId, Long userId) {
        ProjectRole current = roleOf(projectId, userId).orElseThrow(() -> new NotFoundException("Mitglied"));
        if (current == ProjectRole.OWNER) {
            requireAnotherOwner(projectId, "Der letzte Eigentümer kann nicht entfernt werden.");
        }
        delete(projectId, userId);
    }

    /** The current user leaves the project (the last owner cannot leave – delete the project instead). */
    @PreAuthorize(ProjectAccess.READ)
    @Transactional
    public void leave(Long projectId) {
        long me = ProjectAccess.requireCurrentUserId();
        if (roleOf(projectId, me).orElseThrow() == ProjectRole.OWNER) {
            requireAnotherOwner(
                    projectId,
                    "Du bist der einzige Eigentümer. Ernenne zuerst jemand anderen zum Eigentümer oder lösche das Projekt.");
        }
        delete(projectId, me);
    }

    /** Creates an invitation link token (shown once). */
    @PreAuthorize(ProjectAccess.MANAGE)
    @Transactional
    public String createInvitation(Long projectId, ProjectRole role, int validDays) {
        if (role == ProjectRole.OWNER) {
            throw new MembershipException("Eigentümer können nicht per Link eingeladen werden.");
        }
        int days = Math.max(1, Math.min(validDays, MAX_INVITATION_DAYS));
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.sql("""
                        INSERT INTO project_invitation (project_id, token_hash, role, created_by, expires_at)
                        VALUES (:p, :h, :r, :u, :e)
                        """)
                .param("p", projectId)
                .param("h", hash(token))
                .param("r", role.name())
                .param("u", ProjectAccess.requireCurrentUserId())
                .param("e", Timestamp.from(Instant.now().plus(Duration.ofDays(days))))
                .update();
        return token;
    }

    /** Active invitation links (not revoked, not expired). */
    @PreAuthorize(ProjectAccess.MANAGE)
    @Transactional(readOnly = true)
    public List<ProjectInvitation> invitations(Long projectId) {
        return jdbc.sql("""
                        SELECT i.id, i.role, u.display_name, i.created_at, i.expires_at, i.uses
                        FROM project_invitation i LEFT JOIN app_user u ON u.id = i.created_by
                        WHERE i.project_id = :p AND i.revoked_at IS NULL AND i.expires_at > now()
                        ORDER BY i.created_at DESC
                        """)
                .param("p", projectId)
                .query((rs, n) -> new ProjectInvitation(
                        rs.getLong(1),
                        ProjectRole.valueOf(rs.getString(2)),
                        rs.getString(3),
                        rs.getTimestamp(4).toInstant(),
                        rs.getTimestamp(5).toInstant(),
                        rs.getInt(6)))
                .list();
    }

    @PreAuthorize(ProjectAccess.MANAGE)
    @Transactional
    public void revokeInvitation(Long projectId, Long invitationId) {
        int n = jdbc.sql("""
                        UPDATE project_invitation SET revoked_at = now()
                        WHERE id = :id AND project_id = :p AND revoked_at IS NULL
                        """).param("id", invitationId).param("p", projectId).update();
        if (n == 0) {
            throw new NotFoundException("Einladung");
        }
    }

    /** What a link leads to; empty if the token is unknown, expired or revoked. */
    @PreAuthorize("hasAuthority('library:use')")
    @Transactional(readOnly = true)
    public Optional<InvitationPreview> preview(String token) {
        long me = ProjectAccess.requireCurrentUserId();
        return validInvitation(token)
                .map(inv -> new InvitationPreview(
                        inv.projectId(),
                        inv.projectName(),
                        inv.role(),
                        roleOf(inv.projectId(), me).isPresent()));
    }

    /**
     * Joins the project of a valid invitation link and returns its id. Existing members keep their
     * role (a link never downgrades or upgrades anyone).
     */
    @PreAuthorize("hasAuthority('library:use')")
    @Transactional
    public long accept(String token) {
        long me = ProjectAccess.requireCurrentUserId();
        ValidInvitation inv = validInvitation(token)
                .orElseThrow(() -> new MembershipException("Dieser Einladungslink ist ungültig oder abgelaufen."));
        if (roleOf(inv.projectId(), me).isEmpty()) {
            jdbc.sql("""
                            INSERT INTO project_member (project_id, user_id, role) VALUES (:p, :u, :r)
                            ON CONFLICT (project_id, user_id) DO NOTHING
                            """)
                    .param("p", inv.projectId())
                    .param("u", me)
                    .param("r", inv.role().name())
                    .update();
            jdbc.sql("UPDATE project_invitation SET uses = uses + 1 WHERE id = :id")
                    .param("id", inv.id())
                    .update();
        }
        return inv.projectId();
    }

    /** Adds the creator as owner of a new project (called by ProjectService). */
    void addOwner(long projectId, long userId) {
        jdbc.sql("INSERT INTO project_member (project_id, user_id, role) VALUES (:p, :u, 'OWNER')")
                .param("p", projectId)
                .param("u", userId)
                .update();
    }

    private record ValidInvitation(Long id, Long projectId, String projectName, ProjectRole role) {}

    private Optional<ValidInvitation> validInvitation(String token) {
        if (token == null || token.length() < 20 || token.length() > 100) {
            return Optional.empty();
        }
        return jdbc.sql("""
                        SELECT i.id, i.project_id, p.name, i.role FROM project_invitation i
                        JOIN project p ON p.id = i.project_id
                        WHERE i.token_hash = :h AND i.revoked_at IS NULL AND i.expires_at > now()
                        """)
                .param("h", hash(token))
                .query((rs, n) -> new ValidInvitation(
                        rs.getLong(1), rs.getLong(2), rs.getString(3), ProjectRole.valueOf(rs.getString(4))))
                .optional();
    }

    private Optional<ProjectRole> roleOf(Long projectId, Long userId) {
        return jdbc.sql("SELECT role FROM project_member WHERE project_id = :p AND user_id = :u")
                .param("p", projectId)
                .param("u", userId)
                .query(String.class)
                .optional()
                .map(ProjectRole::valueOf);
    }

    private void requireAnotherOwner(Long projectId, String message) {
        // row locks: two owners demoting each other at the same time must not leave the project ownerless
        int owners = jdbc.sql("SELECT user_id FROM project_member WHERE project_id = :p AND role = 'OWNER' FOR UPDATE")
                .param("p", projectId)
                .query(Long.class)
                .list()
                .size();
        if (owners < 2) {
            throw new MembershipException(message);
        }
    }

    private void delete(Long projectId, Long userId) {
        jdbc.sql("DELETE FROM project_member WHERE project_id = :p AND user_id = :u")
                .param("p", projectId)
                .param("u", userId)
                .update();
    }

    static String hash(String token) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
