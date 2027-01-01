package com.cosmetic.scm.mes;

import java.util.List;

import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.mes.EquipmentService.CalibrationReq;
import com.cosmetic.scm.mes.EquipmentService.EquipmentReq;
import com.cosmetic.scm.mes.EquipmentService.EquipmentView;
import com.cosmetic.scm.mes.EquipmentService.StopReq;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/equipment")
@RequiredArgsConstructor
public class EquipmentController {

    private static final String CAN_MANAGE = "hasAnyRole('ADMIN','PRODUCTION','QA','QSO')";

    private final EquipmentService equipment;

    @GetMapping
    public List<EquipmentView> list() {
        return equipment.list();
    }

    @PostMapping
    @PreAuthorize(CAN_MANAGE)
    public EquipmentView create(@Valid @RequestBody EquipmentReq req) {
        return equipment.create(req);
    }

    @PutMapping("/{id}")
    @PreAuthorize(CAN_MANAGE)
    public EquipmentView update(@PathVariable Long id, @Valid @RequestBody EquipmentService.UpdateReq req) {
        return equipment.update(id, req);
    }

    @PostMapping("/{id}/calibrations")
    @PreAuthorize(CAN_MANAGE)
    public EquipmentView calibrate(@PathVariable Long id, @Valid @RequestBody CalibrationReq req) {
        return equipment.calibrate(id, req);
    }

    /** 校准不合格要评估的全部工单。 */
    @GetMapping("/{id}/calibrations/{calibrationId}/affected-orders")
    public List<EquipmentService.AffectedOrder> affectedOrders(@PathVariable Long id, @PathVariable Long calibrationId) {
        return equipment.affectedOrders(id, calibrationId);
    }

    @PostMapping("/{id}/stop")
    @PreAuthorize(CAN_MANAGE)
    public EquipmentView stop(@PathVariable Long id, @Valid @RequestBody StopReq req) {
        return equipment.stop(id, req);
    }

    @PostMapping("/{id}/resume")
    @PreAuthorize("hasAnyRole('QA','QSO')")
    public EquipmentView resume(@PathVariable Long id) {
        return equipment.resume(id);
    }

    @GetMapping("/{id}/maintenance")
    public List<EquipmentService.MaintenanceView> listMaintenance(@PathVariable Long id) {
        return equipment.listMaintenance(id);
    }

    @PostMapping("/{id}/maintenance")
    @PreAuthorize(CAN_MANAGE)
    public EquipmentService.MaintenanceView addMaintenance(@PathVariable Long id, @Valid @RequestBody EquipmentService.MaintenanceReq req) {
        return equipment.addMaintenance(id, req);
    }
}
