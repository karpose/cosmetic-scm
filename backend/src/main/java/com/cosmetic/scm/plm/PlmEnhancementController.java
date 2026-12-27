package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.security.FormulaAccess;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** V108 PLM 完整性增强接口：安全评估人员资质档案、法定节假日历、实验室 100% 分相研发配方。 */
@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
public class PlmEnhancementController {

    private final SafetyAssessorService assessors;
    private final WorkdayCalendarService workdays;
    private final LabFormulaService labFormulas;

    // ---------- 安全评估人员资质档案 ----------

    @GetMapping("/plm/assessors")
    public List<SafetyAssessorService.View> assessors() {
        return assessors.list();
    }

    @PostMapping("/plm/assessors")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO','RA')")
    public SafetyAssessorService.View createAssessor(@Valid @RequestBody SafetyAssessorService.SaveReq req) {
        return assessors.create(req);
    }

    @PutMapping("/plm/assessors/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO','RA')")
    public SafetyAssessorService.View updateAssessor(@PathVariable Long id, @Valid @RequestBody SafetyAssessorService.SaveReq req) {
        return assessors.update(id, req);
    }

    @PostMapping("/plm/assessors/{id}/active")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO','RA')")
    public SafetyAssessorService.View toggleAssessor(@PathVariable Long id, @RequestParam boolean active) {
        return assessors.toggleActive(id, active);
    }

    // ---------- 年度法定节假日与调休上班日历 ----------

    @GetMapping("/plm/workdays")
    public List<WorkdayCalendarService.View> workdays() {
        return workdays.list();
    }

    @PostMapping("/plm/workdays")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO','RA')")
    public WorkdayCalendarService.View upsertWorkday(@Valid @RequestBody WorkdayCalendarService.EntryReq req) {
        return workdays.upsert(req);
    }

    @DeleteMapping("/plm/workdays/{date}")
    @PreAuthorize("hasAnyRole('ADMIN','QA','QSO','RA')")
    public void deleteWorkday(@PathVariable LocalDate date) {
        workdays.delete(date);
    }

    // ---------- 实验室 100% 分相研发配方 ----------

    @GetMapping("/npd/projects/{projectId}/lab-formulas")
    public List<LabFormulaService.FormulaView> labFormulas(@PathVariable Long projectId) {
        FormulaAccess.require();
        return labFormulas.listByProject(projectId);
    }

    @PostMapping("/npd/projects/{projectId}/lab-formulas")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','RD','QA','QSO')")
    public LabFormulaService.FormulaView createLabFormula(@PathVariable Long projectId, @Valid @RequestBody LabFormulaService.SaveReq req) {
        return labFormulas.create(projectId, req);
    }

    @PutMapping("/npd/projects/{projectId}/lab-formulas/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','RD','QA','QSO')")
    public LabFormulaService.FormulaView updateLabFormula(@PathVariable Long projectId, @PathVariable Long id, @Valid @RequestBody LabFormulaService.SaveReq req) {
        return labFormulas.update(projectId, id, req);
    }

    @PostMapping("/npd/projects/{projectId}/lab-formulas/{id}/lock")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','RD','QA','QSO')")
    public LabFormulaService.FormulaView lockLabFormula(@PathVariable Long projectId, @PathVariable Long id) {
        return labFormulas.lockFormula(projectId, id);
    }

    @PostMapping("/npd/projects/{projectId}/lab-formulas/{id}/promote")
    @PreAuthorize("hasAnyRole('ADMIN','MASTER_DATA','RD','QSO')")
    public FormulaService.VersionView promoteLabFormula(@PathVariable Long projectId, @PathVariable Long id,
                                                        @Valid @RequestBody LabFormulaService.PromoteReq req) {
        return labFormulas.promote(projectId, id, req);
    }
}
