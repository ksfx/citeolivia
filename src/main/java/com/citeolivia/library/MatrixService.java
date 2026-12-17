package com.citeolivia.library;

import com.citeolivia.security.ProjectAccess;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Literature matrix (P6): references as rows, own criteria as columns (e.g. method, sample, result).
 * Each cell is a short text with optional page range; on request it is also kept as a knowledge item
 * (type summary, core statement = criterion). Basis for a later AI pre-fill that the user confirms.
 */
@Service
public class MatrixService {

    public static final int MAX_CRITERIA = 20;

    private final JdbcClient jdbc;
    private final ReferenceService references;
    private final KnowledgeService knowledge;

    MatrixService(JdbcClient jdbc, ReferenceService references, KnowledgeService knowledge) {
        this.jdbc = jdbc;
        this.references = references;
        this.knowledge = knowledge;
    }

    public record Criterion(Long id, String name, int position) {}

    /** @param knowledgeItemId linked knowledge item (null if not saved as such) */
    public record Cell(Long referenceId, Long criterionId, String text, String pageRange, Long knowledgeItemId) {

        public String pageLabel() {
            return pageRange == null ? null : "S. " + pageRange;
        }
    }

    public record Row(Reference reference, String label, Map<Long, Cell> cells) {

        public Cell cell(Long criterionId) {
            return cells.get(criterionId);
        }
    }

    public record Matrix(List<Criterion> criteria, List<Row> rows) {}

    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public List<Criterion> criteria(Long projectId) {
        return jdbc.sql("SELECT id, name, position FROM matrix_criterion WHERE project_id = :p ORDER BY position, id")
                .param("p", projectId)
                .query((rs, n) -> new Criterion(rs.getLong(1), rs.getString(2), rs.getInt(3)))
                .list();
    }

    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public Matrix matrix(Long projectId) {
        List<Criterion> criteria = criteria(projectId);
        Map<Long, Map<Long, Cell>> cells = new HashMap<>();
        jdbc.sql("""
                        SELECT reference_entry_id, criterion_id, text, page_range, knowledge_item_id
                        FROM matrix_cell WHERE project_id = :p
                        """)
                .param("p", projectId)
                .query((rs, n) -> {
                    Cell c = new Cell(
                            rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), (Long) rs.getObject(5));
                    cells.computeIfAbsent(c.referenceId(), k -> new LinkedHashMap<>())
                            .put(c.criterionId(), c);
                    return null;
                })
                .list();
        List<Row> rows = new ArrayList<>();
        for (Reference r : references.all(projectId)) {
            rows.add(new Row(r, label(r), cells.getOrDefault(r.getId(), Map.of())));
        }
        return new Matrix(criteria, rows);
    }

    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public Optional<Cell> cell(Long projectId, Long referenceId, Long criterionId) {
        requireCriterion(projectId, criterionId);
        references.get(projectId, referenceId);
        return jdbc.sql("""
                        SELECT reference_entry_id, criterion_id, text, page_range, knowledge_item_id
                        FROM matrix_cell WHERE project_id = :p AND reference_entry_id = :r AND criterion_id = :c
                        """)
                .param("p", projectId)
                .param("r", referenceId)
                .param("c", criterionId)
                .query((rs, n) -> new Cell(
                        rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), (Long) rs.getObject(5)))
                .optional();
    }

    @PreAuthorize(ProjectAccess.EDIT)
    @Transactional
    public long addCriterion(Long projectId, String name) {
        String n = cleanName(name);
        long count = jdbc.sql("SELECT count(*) FROM matrix_criterion WHERE project_id = :p")
                .param("p", projectId)
                .query(Long.class)
                .single();
        if (count >= MAX_CRITERIA) {
            throw new IllegalArgumentException("Höchstens " + MAX_CRITERIA + " Kriterien pro Projekt.");
        }
        return jdbc.sql("""
                        INSERT INTO matrix_criterion (project_id, name, position)
                        VALUES (:p, :n, (SELECT COALESCE(max(position), -1) + 1 FROM matrix_criterion WHERE project_id = :p))
                        RETURNING id
                        """)
                .param("p", projectId)
                .param("n", n)
                .query(Long.class)
                .single();
    }

    @PreAuthorize(ProjectAccess.EDIT)
    @Transactional
    public void renameCriterion(Long projectId, Long criterionId, String name) {
        requireCriterion(projectId, criterionId);
        jdbc.sql("UPDATE matrix_criterion SET name = :n WHERE id = :c")
                .param("n", cleanName(name))
                .param("c", criterionId)
                .update();
    }

    /** Deletes the column with all its cells (linked knowledge items stay). */
    @PreAuthorize(ProjectAccess.EDIT)
    @Transactional
    public void deleteCriterion(Long projectId, Long criterionId) {
        requireCriterion(projectId, criterionId);
        jdbc.sql("DELETE FROM matrix_criterion WHERE id = :c")
                .param("c", criterionId)
                .update();
    }

    /** Moves a column one place left (-1) or right (+1). */
    @PreAuthorize(ProjectAccess.EDIT)
    @Transactional
    public void moveCriterion(Long projectId, Long criterionId, int direction) {
        List<Criterion> all = new ArrayList<>(criteria(projectId));
        int i = -1;
        for (int k = 0; k < all.size(); k++) {
            if (all.get(k).id().equals(criterionId)) {
                i = k;
            }
        }
        int j = i + Integer.signum(direction);
        if (i < 0 || j < 0 || j >= all.size()) {
            return;
        }
        Criterion a = all.get(i);
        all.set(i, all.get(j));
        all.set(j, a);
        for (int k = 0; k < all.size(); k++) {
            jdbc.sql("UPDATE matrix_criterion SET position = :pos WHERE id = :c")
                    .param("pos", k)
                    .param("c", all.get(k).id())
                    .update();
        }
    }

    /**
     * Saves a cell. Empty text removes it (a linked knowledge item stays). With {@code asKnowledge} the
     * cell is also created or updated as knowledge item of the reference.
     */
    @PreAuthorize(ProjectAccess.EDIT)
    @Transactional
    public void saveCell(
            Long projectId, Long referenceId, Long criterionId, String text, String pageRange, boolean asKnowledge) {
        Criterion criterion = requireCriterion(projectId, criterionId);
        references.get(projectId, referenceId);
        String t = text == null ? "" : text.strip();
        String page = pageRange == null || pageRange.isBlank() ? null : pageRange.strip();
        if (t.length() > 2000) {
            throw new IllegalArgumentException("Höchstens 2000 Zeichen pro Zelle.");
        }
        if (page != null && page.length() > 50) {
            throw new IllegalArgumentException("Seitenangabe zu lang.");
        }
        Optional<Cell> existing = cell(projectId, referenceId, criterionId);
        if (t.isEmpty()) {
            jdbc.sql("DELETE FROM matrix_cell WHERE reference_entry_id = :r AND criterion_id = :c")
                    .param("r", referenceId)
                    .param("c", criterionId)
                    .update();
            return;
        }
        Long knowledgeId = existing.map(Cell::knowledgeItemId).orElse(null);
        if (asKnowledge) {
            KnowledgeService.Input input = new KnowledgeService.Input(
                    KnowledgeType.SUMMARY, criterion.name(), t, page, List.of(), false, null);
            if (knowledgeId != null && stillExists(projectId, knowledgeId)) {
                knowledge.update(projectId, knowledgeId, input);
            } else {
                knowledgeId = knowledge.create(projectId, referenceId, input);
            }
        }
        jdbc.sql("""
                        INSERT INTO matrix_cell (reference_entry_id, criterion_id, project_id, text, page_range,
                                                 knowledge_item_id, updated_by, updated_at)
                        VALUES (:r, :c, :p, :t, :page, :k, :u, now())
                        ON CONFLICT (reference_entry_id, criterion_id) DO UPDATE SET
                          text = :t, page_range = :page, knowledge_item_id = :k, updated_by = :u, updated_at = now()
                        """)
                .param("r", referenceId)
                .param("c", criterionId)
                .param("p", projectId)
                .param("t", t)
                .param("page", page)
                .param("k", knowledgeId)
                .param("u", ProjectAccess.requireCurrentUserId())
                .update();
    }

    /** CSV for Excel/LibreOffice: semicolon separated, UTF-8 with BOM. */
    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public String csv(Long projectId) {
        Matrix m = matrix(projectId);
        StringBuilder sb = new StringBuilder("﻿");
        List<String> header = new ArrayList<>(List.of("Titel", "Zitierschlüssel"));
        for (Criterion c : m.criteria()) {
            header.add(c.name());
            header.add(c.name() + " (Seite)");
        }
        sb.append(csvLine(header));
        for (Row r : m.rows()) {
            List<String> line = new ArrayList<>(List.of(r.label(), r.reference().getCitationKey()));
            for (Criterion c : m.criteria()) {
                Cell cell = r.cell(c.id());
                line.add(cell == null ? "" : cell.text());
                line.add(cell == null || cell.pageRange() == null ? "" : cell.pageRange());
            }
            sb.append(csvLine(line));
        }
        return sb.toString();
    }

    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public String markdown(Long projectId) {
        Matrix m = matrix(projectId);
        StringBuilder md = new StringBuilder("| Titel |");
        m.criteria().forEach(c -> md.append(' ').append(md(c.name())).append(" |"));
        md.append("\n|---|");
        m.criteria().forEach(c -> md.append("---|"));
        md.append('\n');
        for (Row r : m.rows()) {
            md.append("| ").append(md(r.label())).append(" |");
            for (Criterion c : m.criteria()) {
                Cell cell = r.cell(c.id());
                md.append(' ');
                if (cell != null) {
                    md.append(md(cell.text()));
                    if (cell.pageRange() != null) {
                        md.append(" (S. ").append(md(cell.pageRange())).append(')');
                    }
                }
                md.append(" |");
            }
            md.append('\n');
        }
        return md.toString();
    }

    private Criterion requireCriterion(Long projectId, Long criterionId) {
        return jdbc.sql("SELECT id, name, position FROM matrix_criterion WHERE id = :c AND project_id = :p")
                .param("c", criterionId)
                .param("p", projectId)
                .query((rs, n) -> new Criterion(rs.getLong(1), rs.getString(2), rs.getInt(3)))
                .optional()
                .orElseThrow(() -> new NotFoundException("Kriterium"));
    }

    private boolean stillExists(Long projectId, Long knowledgeId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM knowledge_item WHERE id = :k AND project_id = :p)")
                .param("k", knowledgeId)
                .param("p", projectId)
                .query(Boolean.class)
                .single();
    }

    /** "Müller 2020: Titel" */
    static String label(Reference r) {
        List<Contributor> people = r.authors().isEmpty() ? r.editors() : r.authors();
        String who = ContributorLines.shortNames(people);
        String year = r.getYear() == null ? "o. J." : r.getYear();
        return (who.isEmpty() ? "" : who + " ") + year + ": " + r.getTitle();
    }

    private static String cleanName(String name) {
        String n = name == null ? "" : name.strip();
        if (n.isEmpty() || n.length() > 100) {
            throw new IllegalArgumentException("Der Name eines Kriteriums muss 1 bis 100 Zeichen lang sein.");
        }
        return n;
    }

    private static String csvLine(List<String> values) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) {
                sb.append(';');
            }
            String v = values.get(i) == null ? "" : values.get(i);
            // neutralise spreadsheet formulas (CSV injection)
            if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0) {
                v = "'" + v;
            }
            sb.append('"')
                    .append(v.replace("\"", "\"\"").replaceAll("\\R", " "))
                    .append('"');
        }
        return sb.append("\r\n").toString();
    }

    private static String md(String s) {
        return s.replace("|", "\\|").replaceAll("\\R", " ");
    }
}
