package com.cosmetic.scm.notify;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.storage.StorageMonitorService;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "spring.datasource.url=jdbc:h2:mem:scm-todo-provider;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "scm.transport.record-grace-days=0" // 示例数据当天的发运也进待办，核对顺序
})
class TodoProviderTest {

    @Autowired List<TodoProvider> providers;
    @Autowired DashboardService dashboard;
    @Autowired StorageMonitorService storage;
    @Autowired TimeProvider time;

    @Test
    void eachKindHasOneRouteDeclaration() {
        Set<String> kinds = new HashSet<>(TodoRouting.kinds());
        for (TodoProvider provider : providers) {
            for (String kind : provider.routes().keySet()) {
                assertThat(kinds.add(kind)).as("待办类型重复声明：%s", kind).isTrue();
            }
        }
    }

    @Test
    @Transactional
    void storageExcursionPrecedesMissingTransportRecord() {
        // 示例主仓 5 天前超温后已恢复。只有最新一条仍超限才进贮存待办。
        Long id = storage.areas().stream().filter(a -> "WH-MAIN-A".equals(a.code())).findFirst().orElseThrow().id();
        storage.record(id, new StorageMonitorService.RecordReq(time.now(), new BigDecimal("31.6"), new BigDecimal("50"), null, null));

        assertThat(dashboard.summary().todos()).extracting(DashboardService.Todo::kind)
                .containsSubsequence("STORAGE_EXCURSION", "TRANSPORT_RECORD_MISSING");
        // 每个实现产生的待办类型都在自己的 routes() 里声明了岗位
        for (TodoProvider provider : providers) {
            assertThat(provider.todos()).extracting(DashboardService.Todo::kind)
                    .as(provider.getClass().getSimpleName()).allMatch(provider.routes()::containsKey);
        }
    }

    @Test
    void routesToExactlyTheResponsibleRoles() {
        assertRoles("STORAGE_EXCURSION", Role.WAREHOUSE, Role.QA, Role.QSO);
        assertRoles("STORAGE_RECORD_MISSING", Role.WAREHOUSE, Role.QA);
        assertRoles("TRANSPORT_NONCONFORM", Role.WAREHOUSE, Role.QA, Role.QSO);
        assertRoles("TRANSPORT_RECORD_MISSING", Role.WAREHOUSE, Role.SALES, Role.PRODUCTION, Role.QA);
        assertRoles("RELEASE", Role.QSO);
    }

    private void assertRoles(String kind, Role... expected) {
        assertThat(Role.values()).as(kind).filteredOn(role -> TodoRouting.concerns(kind, Set.of(role), providers))
                .containsExactlyInAnyOrder(expected);
    }
}
