package com.citeolivia.library;

import com.citeolivia.library.citation.CitationStyle;
import com.citeolivia.security.ProjectAccess;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Knowledge items (Wissenselemente) and the knowledge organizer. */
@Service
public class KnowledgeService {

    private final KnowledgeItemRepository items;
    private final ReferenceRepository references;
    private final ProjectRepository projects;
    private final CategoryService categories;
    private final UserNames userNames;

    KnowledgeService(
            KnowledgeItemRepository items,
            ReferenceRepository references,
            ProjectRepository projects,
            CategoryService categories,
            UserNames userNames) {
        this.items = items;
        this.references = references;
        this.projects = projects;
        this.categories = categories;
        this.userNames = userNames;
    }

    /** Input for creating/updating a knowledge item. */
    public record Input(
            KnowledgeType type,
            String coreStatement,
            String text,
            String pageRange,
            Collection<Long> categoryIds,
            boolean privateItem,
            Long expectedVersion) {}

    /** Section of the knowledge organizer: a category (null = not assigned) with its items. */
    public record Section(CategoryNode category, List<KnowledgeView> items) {}

    @PreAuthorize(ProjectAccess.EDIT)
    @Transactional
    public long create(Long projectId, Long referenceId, Input input) {
        if (referenceId != null) {
            references.findByIdAndProjectId(referenceId, projectId).orElseThrow(() -> new NotFoundException("Titel"));
        }
        KnowledgeItem item = KnowledgeItem.create(projectId, referenceId, ProjectAccess.requireCurrentUserId());
        apply(projectId, item, input);
        return items.save(item).getId();
    }

    @PreAuthorize(ProjectAccess.EDIT)
    @Transactional
    public void update(Long projectId, Long itemId, Input input) {
        KnowledgeItem item = getEditable(projectId, itemId);
        if (input.expectedVersion() != null && !input.expectedVersion().equals(item.getVersion())) {
            throw new StaleEditException("Dieses Wissenselement", userNames.of(item.getUpdatedBy()));
        }
        apply(projectId, item, input);
        try {
            items.save(item);
        } catch (org.springframework.dao.OptimisticLockingFailureException e) {
            throw new StaleEditException("Dieses Wissenselement", null);
        }
    }

    @PreAuthorize(ProjectAccess.EDIT)
    @Transactional
    public void delete(Long projectId, Long itemId) {
        items.delete(getEditable(projectId, itemId));
    }

    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public KnowledgeView view(Long projectId, Long itemId) {
        KnowledgeItem item = get(projectId, itemId);
        Reference reference = item.getReferenceEntryId() == null
                ? null
                : references.findById(item.getReferenceEntryId()).orElse(null);
        return toView(
                item,
                reference,
                style(projectId),
                outlineById(projectId),
                userNames.of(List.of(item.getCreatedBy() == null ? -1L : item.getCreatedBy())));
    }

    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public List<KnowledgeView> forReference(Long projectId, Long referenceId) {
        Reference reference = references
                .findByIdAndProjectId(referenceId, projectId)
                .orElseThrow(() -> new NotFoundException("Titel"));
        CitationStyle style = style(projectId);
        Map<Long, CategoryNode> outline = outlineById(projectId);
        long me = ProjectAccess.requireCurrentUserId();
        List<KnowledgeItem> visible =
                items.findAllByProjectIdAndReferenceEntryIdOrderByCreatedAtAsc(projectId, referenceId).stream()
                        .filter(k -> k.visibleTo(me))
                        .toList();
        Map<Long, String> authors =
                userNames.of(visible.stream().map(KnowledgeItem::getCreatedBy).toList());
        return visible.stream()
                .map(i -> toView(i, reference, style, outline, authors))
                .toList();
    }

    /**
     * Knowledge organizer: all items grouped by category in outline order. An item assigned to several
     * categories appears in each. Items without category come last. With {@code categoryId}, only that
     * category is returned.
     */
    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public List<Section> organizer(Long projectId, Long categoryId) {
        CitationStyle style = style(projectId);
        List<CategoryNode> outline = categories.outline(projectId);
        Map<Long, CategoryNode> outlineById =
                outline.stream().collect(Collectors.toMap(CategoryNode::id, Function.identity()));
        Map<Long, Reference> refs = references.findAllByProjectId(projectId).stream()
                .collect(Collectors.toMap(Reference::getId, Function.identity()));

        Map<Long, List<KnowledgeView>> byCategory = new LinkedHashMap<>();
        List<KnowledgeView> unassigned = new ArrayList<>();
        long me = ProjectAccess.requireCurrentUserId();
        List<KnowledgeItem> visible = items.findAllByProjectIdOrderByCreatedAtAsc(projectId).stream()
                .filter(k -> k.visibleTo(me))
                .toList();
        Map<Long, String> authors =
                userNames.of(visible.stream().map(KnowledgeItem::getCreatedBy).toList());
        for (KnowledgeItem item : visible) {
            KnowledgeView view = toView(item, refs.get(item.getReferenceEntryId()), style, outlineById, authors);
            if (view.categories().isEmpty()) {
                unassigned.add(view);
            }
            for (CategoryNode c : view.categories()) {
                byCategory.computeIfAbsent(c.id(), k -> new ArrayList<>()).add(view);
            }
        }
        List<Section> sections = new ArrayList<>();
        for (CategoryNode node : outline) {
            if (categoryId == null || node.id().equals(categoryId)) {
                sections.add(new Section(node, byCategory.getOrDefault(node.id(), List.of())));
            }
        }
        if (categoryId == null) {
            sections.add(new Section(null, unassigned));
        }
        return sections;
    }

    /** The knowledge organizer as Markdown: outline headings with quotes and citations – a draft to write from. */
    @PreAuthorize(ProjectAccess.READ)
    @Transactional(readOnly = true)
    public String organizerMarkdown(Long projectId) {
        Project project = projects.findById(projectId).orElseThrow(() -> new NotFoundException("Projekt"));
        StringBuilder md = new StringBuilder("# ").append(project.getName()).append("\n\n");
        for (Section section : organizer(projectId, null)) {
            if (section.category() == null && section.items().isEmpty()) {
                continue;
            }
            int level =
                    section.category() == null ? 2 : Math.min(section.category().depth() + 2, 6);
            md.append("#".repeat(level))
                    .append(' ')
                    .append(
                            section.category() == null
                                    ? "Ohne Kategorie"
                                    : section.category().label())
                    .append("\n\n");
            for (KnowledgeView v : section.items()) {
                KnowledgeItem i = v.item();
                if (i.getCoreStatement() != null) {
                    md.append("**")
                            .append(i.getCoreStatement())
                            .append("** _(")
                            .append(i.getType().getLabel())
                            .append(")_\n\n");
                } else {
                    md.append("_").append(i.getType().getLabel()).append("_\n\n");
                }
                String text = i.getText().strip();
                if (i.getType() == KnowledgeType.QUOTE) {
                    md.append("> „").append(text.replace("\n", "\n> ")).append("“");
                } else {
                    md.append(text);
                }
                if (v.citation() != null) {
                    md.append(' ').append(v.citation());
                }
                md.append("\n\n");
            }
        }
        return md.toString();
    }

    private void apply(Long projectId, KnowledgeItem item, Input input) {
        if (input.text() == null || input.text().isBlank()) {
            throw new IllegalArgumentException("Bitte einen Text angeben.");
        }
        KnowledgeType type = input.type() == null ? KnowledgeType.QUOTE : input.type();
        if (item.getReferenceEntryId() == null && type.isCitable()) {
            type = KnowledgeType.THOUGHT;
        }
        long me = ProjectAccess.requireCurrentUserId();
        boolean own = item.getCreatedBy() == null || item.getCreatedBy().equals(me);
        // only the author decides whether an item is private; others keep it shared
        boolean privateItem = own ? input.privateItem() : item.isPrivateItem();
        item.update(
                type,
                ProjectService.blankToNull(input.coreStatement()),
                input.text().strip(),
                ProjectService.blankToNull(input.pageRange()),
                categories.validIds(projectId, input.categoryIds()),
                privateItem,
                me);
    }

    /** Visible item of the project; others' private items do not exist for the current user. */
    private KnowledgeItem get(Long projectId, Long itemId) {
        long me = ProjectAccess.requireCurrentUserId();
        return items.findByIdAndProjectId(itemId, projectId)
                .filter(k -> k.visibleTo(me))
                .orElseThrow(() -> new NotFoundException("Wissenselement"));
    }

    /** Shared items can be changed by all editors, private ones only by their author. */
    private KnowledgeItem getEditable(Long projectId, Long itemId) {
        return get(projectId, itemId); // visible == editable for editors (private ones are only visible to the author)
    }

    private KnowledgeView toView(
            KnowledgeItem item,
            Reference reference,
            CitationStyle style,
            Map<Long, CategoryNode> outline,
            Map<Long, String> authorNames) {
        String source = null;
        String citation = null;
        if (reference != null) {
            List<Contributor> people = reference.authors().isEmpty() ? reference.editors() : reference.authors();
            source = (people.isEmpty() ? reference.getTitle() : ContributorLines.shortNames(people)) + " "
                    + (reference.getYear() == null ? "o. J." : reference.getYear());
            if (item.getType().isCitable()) {
                citation = style.inText(reference, item.getPageRange());
            }
        }
        List<CategoryNode> cats = outline.values().stream()
                .filter(c -> item.categoryIds().contains(c.id()))
                .sorted(java.util.Comparator.comparing(CategoryNode::number, KnowledgeService::compareNumbers))
                .toList();
        long me = ProjectAccess.requireCurrentUserId();
        boolean mine = item.getCreatedBy() != null && item.getCreatedBy() == me;
        return new KnowledgeView(item, reference, source, citation, cats, authorNames.get(item.getCreatedBy()), mine);
    }

    private Map<Long, CategoryNode> outlineById(Long projectId) {
        Map<Long, CategoryNode> map = new LinkedHashMap<>();
        categories.outline(projectId).forEach(c -> map.put(c.id(), c));
        return map;
    }

    private CitationStyle style(Long projectId) {
        return projects.findById(projectId).map(Project::getCitationStyle).orElse(CitationStyle.APA7);
    }

    /** "2.10" after "2.9". */
    static int compareNumbers(String a, String b) {
        String[] x = a.split("\\.");
        String[] y = b.split("\\.");
        for (int i = 0; i < Math.min(x.length, y.length); i++) {
            int c = Integer.compare(Integer.parseInt(x[i]), Integer.parseInt(y[i]));
            if (c != 0) {
                return c;
            }
        }
        return Integer.compare(x.length, y.length);
    }
}
