package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.ClearancePhase;
import com.cosmetic.scm.production.OwnProductionService;
import com.cosmetic.scm.production.ProductionService;
import com.cosmetic.scm.support.MySqlTestDb;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;

/** 自有生产的两处并发：关开关的同时下单、几张单同时抢一个生产区域。 */
@Tag("mysql")
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-own-race;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000")
class OwnProductionRaceTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDb.register(registry, "scm_own_race");
    }

    @Autowired OwnSteps own;
    @Autowired OwnProductionService settings;
    @Autowired ProductionService production;
    @Autowired JdbcTemplate jdbc;
    @Autowired TimeProvider time;

    private Long id(String sql) {
        return jdbc.queryForObject(sql, Long.class);
    }

    private Long order() {
        return production.create(new ProductionService.CreateMoReq(id("select id from partner where code = 'OWN-01'"), id("select id from item where code = 'FG-CRM-002'"),
                BigDecimal.TEN, time.today())).id();
    }

    /** 同时开始，返回成功了几个；业务上被拒的不算，其他错误直接抛出。 */
    private static int together(List<Callable<?>> actions) throws Exception {
        var pool = Executors.newFixedThreadPool(actions.size());
        var ready = new CountDownLatch(actions.size());
        var start = new CountDownLatch(1);
        try {
            List<Future<Boolean>> results = new ArrayList<>();
            for (Callable<?> a : actions) {
                results.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(10, TimeUnit.SECONDS);
                    try {
                        a.call();
                        return true;
                    } catch (BizException e) {
                        return false;
                    }
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            int ok = 0;
            for (Future<Boolean> r : results) {
                ok += r.get(60, TimeUnit.SECONDS) ? 1 : 0;
            }
            return ok;
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void switchNeverClosesOverAnOrderBeingCreated() throws Exception {
        jdbc.update("update mfg_order set status = 'COMPLETED' where mo_type = 'OWN'");
        for (int round = 0; round < 5; round++) {
            own.open();
            List<Callable<?>> actions = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                actions.add(this::order);
            }
            actions.add(() -> settings.change(new OwnProductionService.ChangeReq(false, "并发测试", "-"), OwnSteps.user("admin")));
            assertThat(together(actions)).isPositive();
            // 关上了就不能还有没完工的自产工单
            OwnProductionService.View v = settings.view();
            assertThat(v.enabled() || v.openOrders() == 0).as("第 %s 轮：%s", round, v).isTrue();
            jdbc.update("update mfg_order set status = 'CANCELLED' where mo_type = 'OWN' and status = 'PLANNED'");
        }
        own.open();
    }

    @Test
    void oneAreaIsNeverSharedByTwoOrders() throws Exception {
        own.open();
        for (int round = 0; round < 5; round++) {
            Long area = own.area("并发测试间 " + round);
            List<Callable<?>> actions = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                Long mo = order();
                production.issue(mo);
                actions.add(() -> own.clear(mo, ClearancePhase.BEFORE, area));
            }
            assertThat(together(actions)).isEqualTo(1);
        }
    }
}
