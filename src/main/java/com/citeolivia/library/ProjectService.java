package com.citeolivia.library;

import com.citeolivia.library.citation.CitationStyle;
import com.citeolivia.security.ProjectAccess;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProjectService {

    /** Outline template for theses (Gliederungsvorlage). */
    static final List<String> THESIS_OUTLINE =
            List.of("Einleitung", "Theoretische Grundlagen", "Methodik", "Ergebnisse", "Diskussion", "Fazit");

    private final ProjectRepository projects;
    private final CategoryRepository categories;
    private final MembershipService memberships;
    private final JdbcClient jdbc;

    ProjectService(
            ProjectRepository projects, CategoryRepository categories, MembershipService memberships, JdbcClient jdbc) {
        this.projects = projects;
        this.categories = categories;
        this.memberships = memberships;
        this.jdbc = jdbc;
    }

    /** Project with the user's role and counters for overview lists. */
    public record ProjectOverview(
            Project project, ProjectRole role, long members, long references, long knowledgeItems) {

        public boolean shared() {
            return members > 1;
        }
    }

    /** All projects the user is a member of, newest first. */
    @PreAuthorize(ProjectAccess.CURRENT_USER)
    @Transactional(readOnly = true)
    public List<ProjectOverview> list(Long userId) {
        record Row(Long projectId, ProjectRole role) {}
        List<Row> rows = jdbc.sql("""
                        SELECT m.project_id, m.role FROM project_member m JOIN project p ON p.id = m.project_id
                        WHERE m.user_id = :u ORDER BY p.created_at DESC, p.id DESC
                        """)
                .param("u", userId)
                .query((rs, n) -> new Row(rs.getLong(1), ProjectRole.valueOf(rs.getString(2))))
                .list();
        return rows.stream()
                .map(r -> new ProjectOverview(
                        projects.findById(r.projectId()).orElseThrow(),
                        r.role(),
                        count("SELECT count(*) FROM project_member WHERE project_id = :p", r.projectId(), userId),
                        count("SELECT count(*) FROM reference_entry WHERE project_id = :p", r.projectId(), userId),
                        count(
                                "SELECT count(*) FROM knowledge_item WHERE project_id = :p"
                                        + " AND (NOT private_item OR created_by = :u)",
                                r.projectId(),
                                userId)))
                .toList();
    }

    @PreAuthorize(ProjectAccess.CURRENT_USER_WRITE)
    @Transactional
    public long create(Long userId, String name, String description, boolean thesisOutline) {
        Project project = projects.save(Project.create(userId, name.strip(), blankToNull(description)));
        memberships.addOwner(project.getId(), userId);
        if (thesisOutline) {
            for (int i = 0; i < THESIS_OUTLINE.size(); i++) {
                categories.save(Category.create(project.getId(), null, THESIS_OUTLINE.get(i), i));
            }
        }
        return project.getId();
    }

    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public Project get(Long projectId) {
        return projects.findById(projectId).orElseThrow(() -> new NotFoundException("Projekt"));
    }

    /** Throws AccessDeniedException unless the current user may edit the project (for edit forms). */
    @PreAuthorize(ProjectAccess.EDIT)
    public void requireEdit(Long projectId) {
        // authorization only
    }

    @PreAuthorize(ProjectAccess.MANAGE)
    @Transactional
    public void update(Long projectId, String name, String description, CitationStyle style) {
        Project project = get(projectId);
        project.update(name.strip(), blankToNull(description), style == null ? project.getCitationStyle() : style);
        projects.save(project);
    }

    @PreAuthorize(ProjectAccess.EDIT)
    @Transactional
    public void changeCitationStyle(Long projectId, CitationStyle style) {
        Project project = get(projectId);
        project.update(project.getName(), project.getDescription(), style);
        projects.save(project);
    }

    @PreAuthorize(ProjectAccess.MANAGE)
    @Transactional
    public void delete(Long projectId) {
        projects.deleteById(projectId);
    }

    private long count(String sql, Long projectId, Long userId) {
        var spec = jdbc.sql(sql).param("p", projectId);
        if (sql.contains(":u")) {
            spec = spec.param("u", userId);
        }
        return spec.query(Long.class).single();
    }

    static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
