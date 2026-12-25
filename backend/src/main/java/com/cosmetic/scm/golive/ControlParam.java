package com.cosmetic.scm.golive;

/**
 * 影响质量管控的部署参数清单（GMP 开关和周期）。各服务仍用 {@code @Value} 读取，这里只登记一份说明，用来：
 * 启动时校验取值、把生效值写进审计、在“上线检查”页只读展示。
 * <p>
 * 新增这类参数时：在这里加一项，`application.yml` 写成 {@code ${环境变量:默认值}}，
 * `docker-compose.yml` 和 `.env.example` 同步加上（{@code ControlSettingsTest} 会核对这几处和 {@code @Value} 里的默认值一致）。
 */
public enum ControlParam {

    OEM_REQUIRE_CONTRACT("scm.oem.require-contract-for-order", "SCM_OEM_REQUIRE_CONTRACT_FOR_ORDER", Kind.SWITCH, "false", 0, 0,
            "受托生产", "没有委托生产合同不能下委托单",
            "关闭时只在总览提醒“委托单没有合同依据”；打开后没有已签批、覆盖受托厂和成品的合同不能下委托单"),
    OEM_REQUIRE_SPEC_ACK("scm.oem.require-spec-ack-for-issue", "SCM_OEM_REQUIRE_SPEC_ACK_FOR_ISSUE", Kind.SWITCH, "false", 0, 0,
            "受托生产", "受托厂确认验收标准后才能首次发料",
            "关闭时只提醒；打开后委托单首次发料前，每个品牌供料的物料都要有现行标准且受托厂确认过这一版"),
    OEM_REQUIRE_QSO_REVIEW("scm.oem.require-qso-review-for-release", "SCM_OEM_REQUIRE_QSO_REVIEW_FOR_RELEASE", Kind.SWITCH, "false", 0, 0,
            "受托生产", "受托方质量安全负责人审核后才能上市放行",
            "关闭时只在放行时显示核对结果；打开后委托生产的批次要有受托方质量安全负责人审核记录才能放行，自产和期初不查"),
    OEM_REQUIRE_REPORT_FILE("scm.oem.require-report-file-for-release", "SCM_OEM_REQUIRE_REPORT_FILE_FOR_RELEASE", Kind.SWITCH, "true", 0, 0,
            "受托生产", "委托生产的批次要选出厂检验报告文件才能上市放行",
            "默认打开，需质量部确认。放行时选批次或委托单上的报告附件，记进放行记录；关闭后没选也能放行，自查第 13 项会列出。自产和期初不要求"),
    OEM_RECEIPT_GRACE("scm.oem.receipt-grace-days", "SCM_OEM_RECEIPT_GRACE_DAYS", Kind.DAYS, "3", 0, 365,
            "受托生产", "品牌供料签收宽限天数",
            "默认值需质量部确认。发料后超过这么多天受托厂没签收的进总览待办"),
    OEM_MATERIAL_COUNT_INTERVAL("scm.oem.material-count-interval-months", "SCM_OEM_MATERIAL_COUNT_INTERVAL_MONTHS", Kind.MONTHS, "3", 1, 60,
            "受托生产", "寄存物料对账周期",
            "默认值需质量部确认。受托厂寄存仓有料、超过这么多个月没对账的进总览待办"),
    LABEL_REQUIRE_CHECK("scm.label.require-check-for-release", "SCM_LABEL_REQUIRE_CHECK_FOR_RELEASE", Kind.SWITCH, "false", 0, 0,
            "标签", "标签生产企业没核对清楚要写人工核对说明才能上市放行",
            "关闭时只在放行时显示核对结果；打开后设计稿没登记生产企业、没有设计稿等说不准的，要写人工核对说明。确定印错的不管开关都不能放行"),
    OEM_SUPERVISION_INTERVAL("scm.oem.supervision-interval-days", "SCM_OEM_SUPERVISION_INTERVAL_DAYS", Kind.DAYS, "90", 1, 3650,
            "受托生产", "受托生产监督周期",
            "有在做的委托单、超过这么多天没有监督记录的受托厂进总览待办"),
    RECALL_DRILL_INTERVAL("scm.recall.drill-interval-months", "SCM_RECALL_DRILL_INTERVAL_MONTHS", Kind.MONTHS, "12", 1, 120,
            "召回和退货", "召回演练周期",
            "有过出库、超过这么多个月没有审核过的召回演练进总览待办；GMP 自查第 24 项按同一周期核对"),
    ACCESS_REVIEW_INTERVAL("scm.records.access-review-interval-months", "SCM_RECORDS_ACCESS_REVIEW_INTERVAL_MONTHS", Kind.MONTHS, "6", 1, 120,
            "记录管理", "账号权限复核周期", "默认值需质量部确认。没有有效复核或已超期时提醒，自查第 17 项同步核对"),
    BACKUP_DRILL_INTERVAL("scm.records.backup-drill-interval-months", "SCM_RECORDS_BACKUP_DRILL_INTERVAL_MONTHS", Kind.MONTHS, "12", 1, 120,
            "记录管理", "备份恢复演练周期", "默认值需质量部确认。没有成功演练、已超期或最近失败时提醒，自查第 17 项同步核对"),
    QSO_REPORT_INTERVAL("scm.qso.report-interval-months", "SCM_QSO_REPORT_INTERVAL_MONTHS", Kind.MONTHS, "6", 1, 60,
            "质量安全负责人", "向法定代表人书面报告周期", "默认值需质量部确认。快到期、逾期和没有签收时提醒，自查第 4 项同步核对"),
    QSO_EVALUATION_INTERVAL("scm.qso.evaluation-interval-months", "SCM_QSO_EVALUATION_INTERVAL_MONTHS", Kind.MONTHS, "12", 1, 60,
            "质量安全负责人", "质量安全负责人考核评估周期", "默认值需质量部确认。快到期、逾期和考核不符合要求时提醒，自查第 4 项同步核对"),
    DEPT_ASSESSMENT_INTERVAL("scm.qso.dept-assessment-interval-months", "SCM_QSO_DEPT_ASSESSMENT_INTERVAL_MONTHS", Kind.MONTHS, "12", 1, 60,
            "质量安全负责人", "部门落实质量安全责任制的评估周期", "默认值需质量部确认。快到期、逾期和没有签收时提醒，自查第 3 项同步核对"),
    RETAIN_OBSERVE_INTERVAL("scm.retain.observe-interval-months", "SCM_RETAIN_OBSERVE_INTERVAL_MONTHS", Kind.MONTHS, "6", 1, 60,
            "留样", "留样观察周期",
            "在库留样距上次观察（没观察过的从留样日起）超过这么多个月进总览待办，使用期限届满时再观察一次；GMP 自查第 16 项按同一周期核对。按留样管理制度填"),
    RETURN_DISPOSITION_OVERDUE("scm.return.disposition-overdue-days", "SCM_RETURN_DISPOSITION_OVERDUE_DAYS", Kind.DAYS, "30", 1, 3650,
            "召回和退货", "退货处置超期天数",
            "GMP 自查第 21 项列出超过这么多天还没处置的退货行"),
    STORAGE_MERGE_HOURS("scm.storage-env.excursion-merge-hours", "SCM_STORAGE_ENV_EXCURSION_MERGE_HOURS", Kind.HOURS, "24", 1, 720,
            "贮存和运输", "温湿度超限合并间隔",
            "同一区域、偏差没关、和上次超限相隔不超过这么多小时的超限并进同一次，否则另起一次并生成偏差"),
    STORAGE_DEVIATION_LEVEL("scm.storage-env.excursion-deviation-level", "SCM_STORAGE_ENV_EXCURSION_DEVIATION_LEVEL", Kind.LEVEL, "MINOR", 0, 0,
            "贮存和运输", "温湿度超限生成的偏差等级",
            "可填 MINOR（微小）、MAJOR（重大）、CRITICAL（严重）；偏差挂在贮存区域上，不挂批次，区域里的批次由调查时评估"),
    STOCK_CHECK_INTERVAL("scm.storage-env.stock-check-interval-months", "SCM_STORAGE_ENV_STOCK_CHECK_INTERVAL_MONTHS", Kind.MONTHS, "3", 1, 60,
            "贮存和运输", "在库成品检查周期",
            "默认值需质量部确认。有在库成品、超过这么多个月没检查的仓库进总览待办；GMP 自查第 20 项按同一周期核对"),
    TRANSPORT_GRACE_DAYS("scm.transport.record-grace-days", "SCM_TRANSPORT_RECORD_GRACE_DAYS", Kind.DAYS, "3", 0, 365,
            "贮存和运输", "运输记录登记期限",
            "设了运输条件的成品出库或完工后超过这么多天没登记运输记录的进总览待办；GMP 自查第 20 项按同一期限核对"),
    TRANSPORT_DEVIATION_LEVEL("scm.transport.deviation-level", "SCM_TRANSPORT_DEVIATION_LEVEL", Kind.LEVEL, "MINOR", 0, 0,
            "贮存和运输", "运输不符合生成的偏差等级",
            "可填 MINOR（微小）、MAJOR（重大）、CRITICAL（严重）；只涉及一个批次时偏差挂到批次，重大及以上没关闭时这个批次不能放行"),
    COMPLIANCE_REQUIRE_DOCS("scm.compliance.require-docs-for-release", "SCM_COMPLIANCE_REQUIRE_DOCS", Kind.SWITCH, "false", 0, 0,
            "产品和变更", "合规资料签批后才能上市放行",
            "打开后安全评估和标签没签批的不能上市放行；一上线就打开会拦住所有现存产品，资料补齐后再打开"),
    CONSISTENCY_REQUIRE_REVIEW("scm.compliance.require-consistency-review-for-issue", "SCM_COMPLIANCE_REQUIRE_CONSISTENCY_REVIEW", Kind.SWITCH, "false", 0, 0,
            "产品和变更", "生产一致性审核通过后才能首次发料",
            "关闭时只在总览提醒；打开后这个成品在这家生产方没有审核过、或审核后配方、备案、标签变了的不能发料。最近一次审核不一致的不管开关都不能发料"),
    CONSISTENCY_INTERVAL("scm.compliance.consistency-review-interval-months", "SCM_COMPLIANCE_CONSISTENCY_REVIEW_INTERVAL_MONTHS", Kind.MONTHS, "12", 1, 60,
            "产品和变更", "生产一致性回顾审核周期",
            "默认值需质量部确认。有没完工的生产单、上次审核超过这么多个月的进总览待办，自查第 4 项按同一周期核对"),
    CHANGE_FOR_FORMULA("scm.change.require-for-formula", "SCM_REQUIRE_CHANGE_FOR_FORMULA", Kind.SWITCH, "false", 0, 0,
            "产品和变更", "配方变更要先关联变更控制",
            "打开后发起配方草稿要关联一项实施中的配方或原料变更"),
    CHANGE_FOR_ARTWORK("scm.change.require-for-artwork", "SCM_REQUIRE_CHANGE_FOR_ARTWORK", Kind.SWITCH, "false", 0, 0,
            "产品和变更", "设计稿改版要先关联变更控制",
            "打开后标签设计稿第 2 版起要关联一项已批准的标签、包材或配方变更");

    public enum Kind {
        SWITCH, DAYS, HOURS, MONTHS, LEVEL
    }

    private final String key;
    private final String env;
    private final Kind kind;
    private final String defaultValue;
    private final int min;
    private final int max;
    private final String group;
    private final String label;
    private final String effect;

    ControlParam(String key, String env, Kind kind, String defaultValue, int min, int max, String group, String label, String effect) {
        this.key = key;
        this.env = env;
        this.kind = kind;
        this.defaultValue = defaultValue;
        this.min = min;
        this.max = max;
        this.group = group;
        this.label = label;
        this.effect = effect;
    }

    public String key() {
        return key;
    }

    public String env() {
        return env;
    }

    public Kind kind() {
        return kind;
    }

    public String defaultValue() {
        return defaultValue;
    }

    public int min() {
        return min;
    }

    public int max() {
        return max;
    }

    public String group() {
        return group;
    }

    public String label() {
        return label;
    }

    public String effect() {
        return effect;
    }
}
