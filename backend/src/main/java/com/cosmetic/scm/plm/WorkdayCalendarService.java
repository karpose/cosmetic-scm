package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 年度法定节假日与调休上班日历管理。 */
@Service
@RequiredArgsConstructor
public class WorkdayCalendarService {

    private final WorkdayCalendarRepository repo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record EntryReq(
            @NotNull(message = "请选择日期") LocalDate calDate,
            @NotBlank(message = "请选择类型") String kind,
            @Size(max = 60) String name) {
    }

    public record View(LocalDate calDate, String kind, String kindLabel, String name, String createdBy, LocalDateTime createdAt) {
    }

    public record Sets(Set<LocalDate> holidays, Set<LocalDate> extraWorkdays) {
    }

    @Transactional(readOnly = true)
    public List<View> list() {
        return repo.findAllByOrderByCalDateAsc().stream().map(WorkdayCalendarService::toView).toList();
    }

    @Transactional(readOnly = true)
    public Sets sets() {
        Set<LocalDate> holidays = new HashSet<>();
        Set<LocalDate> workdays = new HashSet<>();
        for (WorkdayCalendar c : repo.findAll()) {
            if (WorkdayCalendar.KIND_HOLIDAY.equals(c.getKind())) {
                holidays.add(c.getCalDate());
            } else if (WorkdayCalendar.KIND_WORKDAY.equals(c.getKind())) {
                workdays.add(c.getCalDate());
            }
        }
        return new Sets(Set.copyOf(holidays), Set.copyOf(workdays));
    }

    @Transactional
    public View upsert(EntryReq req) {
        String kind = req.kind().trim().toUpperCase();
        if (!WorkdayCalendar.KIND_HOLIDAY.equals(kind) && !WorkdayCalendar.KIND_WORKDAY.equals(kind)) {
            throw new BizException("类型必须是 HOLIDAY（法定节假日）或 WORKDAY（调休上班）");
        }
        WorkdayCalendar c = repo.findById(req.calDate()).orElseGet(WorkdayCalendar::new);
        c.setCalDate(req.calDate());
        c.setKind(kind);
        c.setName(req.name() == null || req.name().isBlank() ? null : req.name().trim());
        c.setCreatedBy(currentUser.usernameOrSystem());
        c.setCreatedAt(time.now());
        repo.save(c);
        audit.log("维护节假日历", req.calDate().toString(), kindLabel(kind) + (c.getName() == null ? "" : "：" + c.getName()));
        return toView(c);
    }

    @Transactional
    public void delete(LocalDate date) {
        if (!repo.existsById(date)) {
            throw BizException.notFound("节假日历条目");
        }
        repo.deleteById(date);
        audit.log("删除节假日历", date.toString(), "恢复默认周末判断");
    }

    private static View toView(WorkdayCalendar c) {
        return new View(c.getCalDate(), c.getKind(), kindLabel(c.getKind()), c.getName(), c.getCreatedBy(), c.getCreatedAt());
    }

    private static String kindLabel(String kind) {
        return WorkdayCalendar.KIND_HOLIDAY.equals(kind) ? "法定节假日" : "调休上班";
    }
}
