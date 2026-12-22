package com.cosmetic.scm.staff;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 从业人员健康和培训档案：含个人健康信息，查看和登记都只给管理员和质量部门（同 Capability.VIEW_STAFF_FILE），批准培训计划只给质量安全负责人。 */
@RestController
@RequestMapping("/api/staff")
@PreAuthorize("hasAnyRole('ADMIN','QA','QSO')")
@RequiredArgsConstructor
public class StaffController {

    private final StaffService staff;
    private final TrainingService training;

    @GetMapping
    public StaffService.Overview overview() {
        return staff.overview();
    }

    @GetMapping("/{id}")
    public StaffService.Detail detail(@PathVariable Long id) {
        return staff.detail(id);
    }

    @PostMapping
    public StaffService.StaffView create(@Valid @RequestBody StaffService.StaffReq req) {
        return staff.create(req);
    }

    @PutMapping("/{id}")
    public StaffService.StaffView update(@PathVariable Long id, @Valid @RequestBody StaffService.StaffReq req) {
        return staff.update(id, req);
    }

    @PostMapping("/{id}/leave")
    public StaffService.StaffView leave(@PathVariable Long id, @Valid @RequestBody StaffService.LeaveReq req) {
        return staff.leave(id, req);
    }

    @PostMapping("/{id}/rejoin")
    public StaffService.StaffView rejoin(@PathVariable Long id, @Valid @RequestBody StaffService.RejoinReq req) {
        return staff.rejoin(id, req);
    }

    @PostMapping("/{id}/health-checks")
    public StaffService.HealthView registerHealth(@PathVariable Long id, @Valid @RequestBody StaffService.HealthReq req) {
        return staff.registerHealth(id, req);
    }

    @PostMapping("/{id}/health-checks/{checkId}/void")
    public StaffService.HealthView voidHealth(@PathVariable Long id, @PathVariable Long checkId, @Valid @RequestBody StaffService.VoidReq req) {
        return staff.voidHealth(id, checkId, req);
    }

    @GetMapping("/training")
    public TrainingService.Ledger training() {
        return training.ledger();
    }

    @PostMapping("/training/plans")
    public TrainingService.PlanView createPlan(@Valid @RequestBody TrainingService.PlanReq req) {
        return training.createPlan(req);
    }

    @PostMapping("/training/plans/{id}/items")
    public TrainingService.PlanView addItem(@PathVariable Long id, @Valid @RequestBody TrainingService.ItemReq req) {
        return training.addItem(id, req);
    }

    @PostMapping("/training/plans/{id}/items/{itemId}/remove")
    public TrainingService.PlanView removeItem(@PathVariable Long id, @PathVariable Long itemId) {
        return training.removeItem(id, itemId);
    }

    @PostMapping("/training/plans/{id}/submit")
    public TrainingService.PlanView submit(@PathVariable Long id) {
        return training.submit(id);
    }

    @PostMapping("/training/plans/{id}/approve")
    @PreAuthorize("hasRole('QSO')")
    public TrainingService.PlanView approve(@PathVariable Long id, @Valid @RequestBody TrainingService.ApproveReq req) {
        return training.approve(id, req);
    }

    @PostMapping("/training/plans/{id}/return")
    @PreAuthorize("hasRole('QSO')")
    public TrainingService.PlanView sendBack(@PathVariable Long id, @Valid @RequestBody TrainingService.ReasonReq req) {
        return training.sendBack(id, req);
    }

    @PostMapping("/training/plans/{id}/adjust")
    public TrainingService.PlanView adjust(@PathVariable Long id, @Valid @RequestBody TrainingService.ReasonReq req) {
        return training.adjust(id, req);
    }

    @PostMapping("/training/sessions")
    public TrainingService.SessionView register(@Valid @RequestBody TrainingService.SessionReq req) {
        return training.register(req);
    }

    @PostMapping("/training/sessions/{id}/void")
    public TrainingService.SessionView voidSession(@PathVariable Long id, @Valid @RequestBody TrainingService.ReasonReq req) {
        return training.voidSession(id, req);
    }
}
