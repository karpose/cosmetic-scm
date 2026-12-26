package com.cosmetic.scm;

import java.util.List;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.domain.ClearancePhase;
import com.cosmetic.scm.domain.StepStatus;
import com.cosmetic.scm.mes.MesService;
import com.cosmetic.scm.mes.RoutingService;
import com.cosmetic.scm.mes.WorkAreaRepository;
import com.cosmetic.scm.mes.WorkAreaService;
import com.cosmetic.scm.production.OwnProductionService;
import com.cosmetic.scm.security.AppUser;

import org.springframework.stereotype.Component;

/** 自产的测试共用的准备动作：打开自有生产、签批工艺路线、登记生产区域、把批记录做完。 */
@Component
@RequiredArgsConstructor
public class OwnSteps {

    private final OwnProductionService own;
    private final RoutingService routings;
    private final WorkAreaService areas;
    private final WorkAreaRepository areaRepo;
    private final MesService mes;

    public void open() {
        if (!own.view().enabled()) {
            own.change(new OwnProductionService.ChangeReq(true, "测试", "-"), user("admin"));
        }
    }

    /** 一道工序的工艺路线，签批生效。 */
    public void route(Long fgItemId) {
        route(fgItemId, List.of(new RoutingService.StepReq("配制和灌装", null, false, null, null, null, null)));
    }

    public void route(Long fgItemId, List<RoutingService.StepReq> steps) {
        Long id = routings.submit(fgItemId, new RoutingService.SubmitReq(steps, "测试")).get(0).id();
        routings.decide(fgItemId, id, new RoutingService.DecideReq(true, null, "-"), user("someone-else"));
    }

    public Long area(String name) {
        return areaRepo.findAllByOrderByName().stream().filter(a -> a.getName().equals(name)).findFirst().map(a -> a.getId())
                .orElseGet(() -> areas.create(new WorkAreaService.AreaReq(name, null)).id());
    }

    public MesService.RecordView clear(Long moId, ClearancePhase phase, Long areaId) {
        return mes.clearance(moId, new MesService.ClearanceReq(phase, areaId, null, true, true, true, null, "-"), user("qa1"));
    }

    /** 没有过程检验和设备要求的批记录，从清场做到清场。 */
    public void record(Long moId, Long areaId) {
        clear(moId, ClearancePhase.BEFORE, areaId);
        for (MesService.StepView s : mes.record(moId).steps()) {
            if (s.status() == StepStatus.PENDING) {
                mes.recordStep(moId, s.stepNo(), new MesService.StepReq(null, null));
                if (s.critical()) {
                    mes.review(moId, s.stepNo(), user("qa1"));
                }
            }
        }
        clear(moId, ClearancePhase.AFTER, areaId);
    }

    public static AppUser user(String name) {
        AppUser u = new AppUser();
        u.setUsername(name);
        u.setDisplayName(name);
        return u;
    }
}
