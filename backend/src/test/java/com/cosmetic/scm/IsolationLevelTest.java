package com.cosmetic.scm;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 测试和生产的隔离级别必须一样（读已提交），否则并发问题只在一边出现。
 * 这个类在 H2 和 MySQL 上都跑（CI 的“MySQL 并发测试”任务跑 MySQL 那一遍）。
 */
@Tag("mysql")
@SpringBootTest
@ActiveProfiles("test")
@TestPropertySource(properties = "spring.datasource.url=jdbc:h2:mem:scm-isolation;MODE=MySQL;DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=20000")
class IsolationLevelTest {

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        MySqlTestDb.register(registry, "scm_isolation");
    }

    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    @Test
    void everyConnectionStartsInReadCommitted() throws Exception {
        try (Connection c = dataSource.getConnection()) {
            assertThat(c.getTransactionIsolation()).isEqualTo(Connection.TRANSACTION_READ_COMMITTED);
        }
        // 再从数据库这边确认一遍，不只看驱动缓存的值
        String level = MySqlTestDb.enabled()
                ? jdbc.queryForObject("select @@transaction_isolation", String.class)
                : jdbc.queryForObject("select isolation_level from information_schema.sessions where session_id = session_id()", String.class);
        assertThat(level).isIn("READ-COMMITTED", "READ COMMITTED");
    }

    @Test
    void writeTransactionSeesRowsCommittedAfterItsFirstRead() throws Exception {
        // 可重复读下第二次查询还是 0：这正是“锁必须是事务第一句”的来源
        assertThat(countAfterConcurrentInsert(TransactionDefinition.ISOLATION_DEFAULT, "ISO-RC-")).isEqualTo(1);
    }

    @Test
    void exportStyleTransactionKeepsOneSnapshotAndPoolGoesBackToReadCommitted() throws Exception {
        // ReportService.export 单独要可重复读：同一事务里后一次查询看不到别人刚提交的行
        assertThat(countAfterConcurrentInsert(TransactionDefinition.ISOLATION_REPEATABLE_READ, "ISO-RR-")).isZero();
        // 连接还回池里后恢复成读已提交，不会把可重复读带给下一个事务
        everyConnectionStartsInReadCommitted();
        assertThat(countAfterConcurrentInsert(TransactionDefinition.ISOLATION_DEFAULT, "ISO-AFTER-")).isEqualTo(1);
    }

    /** 事务里先查一次，另一个事务插一行并提交，再查一次，返回第二次比第一次多几行。 */
    private int countAfterConcurrentInsert(int isolation, String prefix) throws Exception {
        String key = prefix + System.nanoTime();
        TransactionTemplate outer = new TransactionTemplate(txManager);
        outer.setIsolationLevel(isolation);
        ExecutorService other = Executors.newSingleThreadExecutor();
        try {
            Integer diff = outer.execute(s -> {
                int before = count(prefix);
                try {
                    other.submit(() -> new TransactionTemplate(txManager).executeWithoutResult(t ->
                            jdbc.update("insert into doc_sequence (seq_key, seq_value) values (?, 0)", key)))
                            .get(30, TimeUnit.SECONDS);
                } catch (Exception e) {
                    throw new IllegalStateException(e);
                }
                return count(prefix) - before;
            });
            return diff;
        } finally {
            other.shutdownNow();
        }
    }

    private int count(String prefix) {
        return jdbc.queryForObject("select count(*) from doc_sequence where seq_key like ?", Integer.class, prefix + "%");
    }
}
