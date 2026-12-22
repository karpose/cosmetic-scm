package com.cosmetic.scm.staff;

import static com.cosmetic.scm.report.ReportTable.row;

import java.util.List;

import com.cosmetic.scm.report.ReportDefinition;
import com.cosmetic.scm.report.ReportTable;
import com.cosmetic.scm.security.Capability;

import lombok.RequiredArgsConstructor;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 本模块的导出报表：从业人员档案、健康检查（按检查日期）、培训计划、培训档案（一人一行，按培训日期）。 */
@Configuration(proxyBeanMethods = false)
@RequiredArgsConstructor
public class StaffReports {

    private final StaffService staff;
    private final TrainingService training;

    @Bean
    ReportDefinition staffFilesExport() {
        return ReportDefinition.of("staff-files", Capability.VIEW_STAFF_FILE, (from, to) -> new ReportTable("从业人员档案",
                List.of("工号", "姓名", "账号", "部门", "岗位", "直接从事生产活动", "入职日期", "上岗日期", "离职日期", "健康检查", "最近检查", "有效期至", "上岗考核合格日期"),
                staff.exportStaff().stream().map(s -> row(s.staffNo(), s.name(), s.username(), s.departmentName(), s.postName(), yes(s.directProduction()),
                        s.hiredOn(), s.postSince(), s.leftOn(), s.healthLabel(), s.checkedOn(), s.validUntil(), s.postPassedOn())).toList()));
    }

    @Bean
    ReportDefinition healthChecksExport() {
        return ReportDefinition.of("staff-health-checks", Capability.VIEW_STAFF_FILE, (from, to) -> new ReportTable("从业人员健康检查",
                List.of("工号", "姓名", "岗位", "检查日期", "有效期至", "检查机构", "健康证明编号", "结论", "岗位安排", "登记人", "登记时间", "作废原因", "作废人", "作废时间"),
                staff.exportHealth(from, to).stream().map(r -> row(r.staff().getStaffNo(), r.staff().getName(), r.staff().getPostName(), r.check().checkedOn(),
                        r.check().validUntil(), r.check().institution(), r.check().certNo(), r.check().fit() ? "可以直接从事生产活动" : "不宜直接从事生产活动",
                        r.check().handling(), r.check().createdBy(), r.check().createdAt(), r.check().voidReason(), r.check().voidedBy(), r.check().voidedAt())).toList()));
    }

    @Bean
    ReportDefinition trainingPlansExport() {
        return ReportDefinition.of("staff-training-plans", Capability.VIEW_STAFF_FILE, (from, to) -> new ReportTable("培训计划",
                List.of("年份", "版本", "状态", "批准人", "批准时间", "类型", "内容类别", "主题", "培训对象", "计划完成日期", "学时", "已培训"),
                training.exportPlans().stream().flatMap(p -> p.items().stream().map(i -> row(p.planYear(), p.versionNo(), p.statusLabel(), p.approvedBy(),
                        p.approvedAt(), i.kindLabel(), i.categoryLabel(), i.topic(), i.audience(), i.dueOn(), i.hours(), yes(i.done())))).toList()));
    }

    @Bean
    ReportDefinition trainingRecordsExport() {
        return ReportDefinition.of("staff-training-records", Capability.VIEW_STAFF_FILE, (from, to) -> new ReportTable("培训档案",
                List.of("培训编号", "培训日期", "类型", "内容类别", "主题", "培训内容", "方式", "学时", "讲师或机构", "培训岗位", "姓名", "登记时岗位", "考核方式", "考核结果", "成绩",
                        "登记人", "作废原因"),
                training.exportSessions(from, to).stream().flatMap(t -> t.attendees().stream().map(a -> row(t.sessionNo(), t.trainedOn(), t.kindLabel(),
                        t.categoryLabel(), t.topic(), t.content(), t.methodLabel(), t.hours(), t.trainer(), t.targetPost(), a.name(), a.postName(), t.assessMethod(),
                        a.passed() == null ? "没有考核" : a.passed() ? "合格" : "不合格", a.score(), t.createdBy(), t.voidReason()))).toList()));
    }

    private static String yes(boolean b) {
        return b ? "是" : "否";
    }
}
