package com.cosmetic.scm.support;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * 并发测试换到真实的 MySQL 8 上跑。H2 和 MySQL 的锁、快照、DATETIME 小数秒都不一样，
 * “锁必须是事务第一句”这类问题只在 MySQL 上出现过。
 *
 * <p>平时的 {@code mvn test} 不开（不需要 Docker），用例照常跑在各自的 H2 内存库上。
 * 带 {@code -Dscm.test.mysql=true} 时，所有调用 {@link #register} 的测试类共用一个 MySQL 容器，
 * 每个类一个独立的库（和 H2 时每个类一个内存库对应），Flyway 从空库迁移、写示例数据。
 * CI 的“MySQL 并发测试”任务用 {@code -Dgroups=mysql} 只跑标了 {@code @Tag("mysql")} 的类。
 */
public final class MySqlTestDb {

    public static final String ENABLED = "scm.test.mysql";

    /** 和 docker-compose.yml 一致：MySQL 8.0、utf8mb4、0900_ai_ci（法规目录的对照键依赖这个排序规则）。 */
    private static final DockerImageName IMAGE = DockerImageName.parse("mysql:8.0");

    private static MySQLContainer<?> container;

    private MySqlTestDb() {
    }

    public static boolean enabled() {
        return Boolean.getBoolean(ENABLED);
    }

    /** 开了 MySQL 时把数据源换成容器里名为 {@code database} 的新库；没开时什么都不做，用类上 @TestPropertySource 的 H2。 */
    public static void register(DynamicPropertyRegistry registry, String database) {
        if (!enabled()) {
            return;
        }
        MySQLContainer<?> c = container();
        createDatabase(c, database);
        String url = "jdbc:mysql://" + c.getHost() + ":" + c.getMappedPort(MySQLContainer.MYSQL_PORT) + "/" + database
                + "?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai&useSSL=false&allowPublicKeyRetrieval=true";
        registry.add("spring.datasource.url", () -> url);
        registry.add("spring.datasource.username", c::getUsername);
        registry.add("spring.datasource.password", c::getPassword);
        registry.add("spring.datasource.driver-class-name", () -> "com.mysql.cj.jdbc.Driver");
    }

    private static synchronized MySQLContainer<?> container() {
        if (container == null) {
            MySQLContainer<?> c = new MySQLContainer<>(IMAGE)
                    .withCommand("--character-set-server=utf8mb4", "--collation-server=utf8mb4_0900_ai_ci");
            c.start();
            container = c;
        }
        return container;
    }

    private static void createDatabase(MySQLContainer<?> c, String database) {
        if (!database.matches("[a-z0-9_]+")) {
            throw new IllegalArgumentException("库名只能用小写字母、数字和下划线：" + database);
        }
        // 测试账号只对容器默认库有权限，建库和授权用 root（MySQLContainer 的 root 密码和测试账号相同）
        String rootUrl = "jdbc:mysql://" + c.getHost() + ":" + c.getMappedPort(MySQLContainer.MYSQL_PORT)
                + "/?useSSL=false&allowPublicKeyRetrieval=true";
        try (Connection conn = DriverManager.getConnection(rootUrl, "root", c.getPassword());
             Statement st = conn.createStatement()) {
            st.execute("DROP DATABASE IF EXISTS " + database);
            st.execute("CREATE DATABASE " + database + " CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci");
            st.execute("GRANT ALL PRIVILEGES ON " + database + ".* TO '" + c.getUsername() + "'@'%'");
        } catch (SQLException e) {
            throw new IllegalStateException("在 MySQL 测试容器里建库失败：" + database, e);
        }
    }
}
