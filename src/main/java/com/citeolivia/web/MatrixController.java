package com.citeolivia.web;

import com.citeolivia.library.MatrixService;
import com.citeolivia.library.Project;
import com.citeolivia.library.ProjectService;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

/** Literature matrix (P6). Cells are edited inline via htmx (server-rendered fragments). */
@Controller
@RequestMapping("/projects/{projectId}/matrix")
class MatrixController {

    private final ProjectService projects;
    private final MatrixService matrix;

    MatrixController(ProjectService projects, MatrixService matrix) {
        this.projects = projects;
        this.matrix = matrix;
    }

    @ModelAttribute("project")
    Project project(@PathVariable Long projectId) {
        return projects.get(projectId);
    }

    @GetMapping
    String index(@PathVariable Long projectId, Model model) {
        model.addAttribute("matrix", matrix.matrix(projectId));
        return "matrix/index";
    }

    @PostMapping("/criteria")
    String add(@PathVariable Long projectId, @RequestParam String name, RedirectAttributes redirect) {
        try {
            matrix.addCriterion(projectId, name);
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/projects/" + projectId + "/matrix";
    }

    @PostMapping("/criteria/{criterionId}/rename")
    String rename(
            @PathVariable Long projectId,
            @PathVariable Long criterionId,
            @RequestParam String name,
            RedirectAttributes redirect) {
        try {
            matrix.renameCriterion(projectId, criterionId, name);
        } catch (IllegalArgumentException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/projects/" + projectId + "/matrix";
    }

    @PostMapping("/criteria/{criterionId}/move")
    String move(@PathVariable Long projectId, @PathVariable Long criterionId, @RequestParam int direction) {
        matrix.moveCriterion(projectId, criterionId, direction);
        return "redirect:/projects/" + projectId + "/matrix";
    }

    @PostMapping("/criteria/{criterionId}/delete")
    String delete(@PathVariable Long projectId, @PathVariable Long criterionId) {
        matrix.deleteCriterion(projectId, criterionId);
        return "redirect:/projects/" + projectId + "/matrix";
    }

    /** htmx: a cell (after cancel). */
    @GetMapping("/cells/{referenceId}/{criterionId}")
    String cell(
            @PathVariable Long projectId, @PathVariable Long referenceId, @PathVariable Long criterionId, Model model) {
        return cellView(projectId, referenceId, criterionId, model);
    }

    /** htmx: inline edit form of a cell. */
    @GetMapping("/cells/{referenceId}/{criterionId}/edit")
    String edit(
            @PathVariable Long projectId, @PathVariable Long referenceId, @PathVariable Long criterionId, Model model) {
        projects.requireEdit(projectId);
        model.addAttribute(
                "cell", matrix.cell(projectId, referenceId, criterionId).orElse(null));
        model.addAttribute("referenceId", referenceId);
        model.addAttribute("criterionId", criterionId);
        return "matrix/cell :: cellEdit";
    }

    @PostMapping("/cells/{referenceId}/{criterionId}")
    String save(
            @PathVariable Long projectId,
            @PathVariable Long referenceId,
            @PathVariable Long criterionId,
            @RequestParam(defaultValue = "") String text,
            @RequestParam(required = false) String pageRange,
            @RequestParam(defaultValue = "false") boolean asKnowledge,
            Model model) {
        try {
            matrix.saveCell(projectId, referenceId, criterionId, text, pageRange, asKnowledge);
        } catch (IllegalArgumentException e) {
            model.addAttribute("cellError", e.getMessage());
        }
        return cellView(projectId, referenceId, criterionId, model);
    }

    @GetMapping("/export.csv")
    ResponseEntity<String> csv(@PathVariable Long projectId) {
        return download(matrix.csv(projectId), "literaturmatrix.csv", "text/csv");
    }

    @GetMapping("/export.md")
    ResponseEntity<String> markdown(@PathVariable Long projectId) {
        return download(matrix.markdown(projectId), "literaturmatrix.md", "text/markdown");
    }

    private String cellView(Long projectId, Long referenceId, Long criterionId, Model model) {
        model.addAttribute(
                "cell", matrix.cell(projectId, referenceId, criterionId).orElse(null));
        model.addAttribute("referenceId", referenceId);
        model.addAttribute("criterionId", criterionId);
        return "matrix/cell :: cellView";
    }

    private static ResponseEntity<String> download(String body, String fileName, String type) {
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment()
                                .filename(fileName, StandardCharsets.UTF_8)
                                .build()
                                .toString())
                .contentType(new MediaType(MediaType.parseMediaType(type), StandardCharsets.UTF_8))
                .body(body);
    }
}
