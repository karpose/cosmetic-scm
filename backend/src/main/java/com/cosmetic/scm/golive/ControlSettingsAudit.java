package com.cosmetic.scm.golive;

import java.util.List;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;

import com.cosmetic.scm.audit.AuditLog;
import com.cosmetic.scm.audit.AuditRepository;
import com.cosmetic.scm.audit.AuditService;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 管控参数改在部署配置里，系统里没有修改入口，所以每次启动和上一次记下的生效值比对：首次启动或有变化时写一条审计
 * （操作人“系统”），事后能查到哪天起开关被打开或周期被改了。没变化不写。审计只能说明“重启后生效值变了”，
 * 查不到是谁改的配置文件，谁改的要靠部署变更记录。
 */
@Slf4j
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
@RequiredArgsConstructor
public class ControlSettingsAudit implements ApplicationRunner {

    public static final String ACTION = "管控参数生效值";
    static final String TARGET = "部署配置";

    private final ControlSettings settings;
    private final AuditRepository auditLogs;
    private final AuditService audit;

    @Override
    @Transactional
    public void run(ApplicationArguments args) {
        String snapshot = settings.snapshot();
        String previous = auditLogs.findFirstByActionOrderByIdDesc(ACTION).map(AuditLog::getDetail).orElse(null);
        if (previous == null) {
            audit.log(ACTION, TARGET, ControlSettings.SNAPSHOT_PREFIX + snapshot + ControlSettings.DIFF_SEPARATOR + "首次记录");
            return;
        }
        List<String> changes = settings.changesSince(ControlSettings.parseSnapshot(previous));
        if (changes.isEmpty()) {
            return;
        }
        log.warn("管控参数和上次启动时不同：{}", String.join("；", changes));
        audit.log(ACTION, TARGET, ControlSettings.SNAPSHOT_PREFIX + snapshot + ControlSettings.DIFF_SEPARATOR
                + "和上次启动相比：" + String.join("；", changes));
    }
}
