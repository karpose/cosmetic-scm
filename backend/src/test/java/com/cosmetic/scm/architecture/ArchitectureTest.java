package com.cosmetic.scm.architecture;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.security.CurrentUser;
import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaField;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.domain.JavaMethodReference;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OneToOne;
import org.junit.jupiter.api.Test;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noFields;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * CLAUDE.md 里能写成测试的架构规则。规则只靠人记，读的人以为没有跨模块调用，实际看不清依赖关系
 * （2026-12-20 架构评审第 5 条）。纯静态分析，不起 Spring，几秒跑完。
 *
 * <p>跨模块注入业务服务用“只减不增”的清单：新增一条要先想清楚能不能改成只读仓库，
 * 确实需要再加进 {@code architecture/cross-module-services.txt} 并在 PR 里说明；去掉一条后要从清单删掉，
 * 否则测试也会失败，这样清单始终和代码一致。</p>
 */
class ArchitectureTest {

    private static final String ROOT = "com.cosmetic.scm";

    private static final JavaClasses MAIN = new ClassFileImporter()
            .withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
            .importPackages(ROOT);

    /** 纯规则和枚举不能依赖框架或业务模块，单元测试才能不起 Spring。 */
    @Test
    void domainDependsOnlyOnJdk() {
        classes().that().resideInAPackage(ROOT + ".domain..")
                .should().onlyDependOnClassesThat().resideInAnyPackage("java..", "javax.crypto..", "lombok..", ROOT + ".domain..")
                .because("domain 和 domain.rules 是纯 Java，不依赖 Spring、JPA 或业务模块（CLAUDE.md“架构”）")
                .check(MAIN);
    }

    /** 实体之间只用 Long 外键，列表视图靠 MasterLookup 组装。 */
    @Test
    void entitiesUseLongForeignKeysNotJpaAssociations() {
        noFields().should().beAnnotatedWith(OneToMany.class)
                .orShould().beAnnotatedWith(ManyToOne.class)
                .orShould().beAnnotatedWith(OneToOne.class)
                .orShould().beAnnotatedWith(ManyToMany.class)
                .because("实体之间只用 Long 外键字段，不用 JPA 关联映射（CLAUDE.md“架构”）")
                .check(MAIN);
    }

    /** 日期按上海算：LocalDate.now() 用的是服务器时区。Instant.now() 与时区无关，不限制。 */
    @Test
    void businessTimeComesFromTimeProvider() {
        Set<String> zoned = Set.of("java.time.LocalDate", "java.time.LocalDateTime", "java.time.LocalTime",
                "java.time.ZonedDateTime", "java.time.OffsetDateTime", "java.time.YearMonth", "java.time.Year");
        DescribedPredicate<JavaMethodCall> nowCall = DescribedPredicate.describe("java.time 的 now()",
                call -> call.getName().equals("now") && zoned.contains(call.getTargetOwner().getName()));
        noClasses().that().doNotHaveFullyQualifiedName(TimeProvider.class.getName())
                .should().callMethodWhere(nowCall)
                .because("时间取 TimeProvider.today()/now()（Asia/Shanghai），不要直接 LocalDate.now()（CLAUDE.md“代码约定”）")
                .check(MAIN);
    }

    /**
     * 读事务里不能调加锁查询：MySQL 上只读事务里 FOR UPDATE 会报错，H2 不报，CI 测不出来。
     * 只看方法自己（含它里面的 lambda）直接调的仓库方法。
     */
    @Test
    void lockingQueriesAreNotCalledFromReadOnlyTransactions() {
        assertThat(lockCallsInReadOnlyTransactions(MAIN))
                .as("这些只读事务调了加锁查询（lockById 等只在写事务里用，CLAUDE.md“必须保持的规则”）")
                .isEmpty();
    }

    static List<String> lockCallsInReadOnlyTransactions(JavaClasses classes) {
        List<String> violations = new ArrayList<>();
        for (JavaClass c : classes) {
            for (JavaMethod m : c.getMethods()) {
                if (isLambda(m) || !readOnly(m)) continue;
                for (JavaCodeUnit unit : withLambdas(m)) {
                    for (JavaMethodCall call : unit.getMethodCallsFromSelf()) {
                        resolve(call).filter(ArchitectureTest::locks).ifPresent(target -> violations.add(
                                c.getSimpleName() + "." + m.getName() + " -> "
                                        + target.getOwner().getSimpleName() + "." + target.getName()));
                    }
                }
            }
        }
        return violations;
    }

    /**
     * 门户接口必须按本单位过滤：/api/portal/** 下每个接口方法都要（直接或经服务）调到
     * CurrentUser.portalPartnerId()，别人的数据一律当“不存在”。
     */
    @Test
    void portalEndpointsFilterByPortalPartner() {
        assertThat(portalEndpoints(MAIN).size()).as("应该找到门户接口，找不到说明判断条件失效了").isGreaterThan(20);
        assertThat(portalEndpointsWithoutPartnerFilter(MAIN))
                .as("这些门户接口没有调到 CurrentUser.portalPartnerId()（CLAUDE.md“权限边界”）")
                .isEmpty();
    }

    static List<JavaMethod> portalEndpoints(JavaClasses classes) {
        List<JavaMethod> endpoints = new ArrayList<>();
        for (JavaClass c : classes) {
            if (!classPath(c).startsWith("/api/portal")) continue;
            c.getMethods().stream().filter(ArchitectureTest::isEndpoint).forEach(endpoints::add);
        }
        return endpoints;
    }

    static List<String> portalEndpointsWithoutPartnerFilter(JavaClasses classes) {
        return portalEndpoints(classes).stream()
                .filter(m -> !reachesPortalPartnerId(m))
                .map(m -> m.getOwner().getSimpleName() + "." + m.getName())
                .toList();
    }

    /** 自定义规则不能“永远通过”：用 fixtures 里的反例确认它们真能抓到问题。 */
    @Test
    void customRulesCatchTheFixtures() {
        JavaClasses fixtures = new ClassFileImporter().importPackages(ROOT + ".architecture.fixtures");
        assertThat(lockCallsInReadOnlyTransactions(fixtures)).containsExactlyInAnyOrder(
                "FixtureReadOnlyService.readLocks -> FixtureRepository.lockById",
                "FixtureReadOnlyService.readLocksInLambda -> FixtureRepository.lockNative");
        assertThat(portalEndpoints(fixtures)).hasSize(3);
        assertThat(portalEndpointsWithoutPartnerFilter(fixtures)).containsExactly("FixturePortalController.all");
    }

    /**
     * 跨模块注入业务服务只减不增。审计、单号、库存、签批、附件是公共入口，不算；
     * 示例数据只通过业务服务写入（CLAUDE.md），demo 包不算。
     */
    @Test
    void crossModuleServiceInjectionOnlyShrinks() {
        Set<String> actual = new TreeSet<>();
        for (JavaClass c : MAIN) {
            String from = module(c);
            if (from.isEmpty() || from.equals("demo")) continue;
            for (JavaField f : c.getFields()) {
                if (f.getModifiers().contains(JavaModifier.STATIC)) continue;
                JavaClass t = f.getRawType();
                if (!t.isAnnotatedWith(Service.class) || !t.getPackageName().startsWith(ROOT)) continue;
                if (module(t).equals(from) || SHARED_SERVICES.contains(t.getName())) continue;
                actual.add(from + "." + c.getSimpleName() + " -> " + module(t) + "." + t.getSimpleName());
            }
        }
        Set<String> added = new TreeSet<>(actual);
        added.removeAll(ALLOWED_CROSS_MODULE_SERVICES);
        Set<String> removed = new TreeSet<>(ALLOWED_CROSS_MODULE_SERVICES);
        removed.removeAll(actual);
        assertThat(added)
                .as("新增了跨模块注入业务服务。优先改成只读仓库或 domain.rules；确实需要时加进 test/resources/architecture/cross-module-services.txt 并在 PR 里说明")
                .isEmpty();
        assertThat(removed)
                .as("这些跨模块注入已经去掉了，请从 test/resources/architecture/cross-module-services.txt 删除，清单只减不增")
                .isEmpty();
    }

    // ---------------------------------------------------------------- 清单

    /** 公共入口：任何模块都可以注入。 */
    private static final Set<String> SHARED_SERVICES = Set.of(
            ROOT + ".audit.AuditService",
            ROOT + ".common.DocNoService",
            ROOT + ".inventory.InventoryService",
            ROOT + ".security.SignatureService",
            ROOT + ".attachment.AttachmentService");

    /** 现状清单在 src/test/resources/architecture/cross-module-services.txt，只减不增。 */
    private static final String ALLOWED_FILE = "/architecture/cross-module-services.txt";
    private static final Set<String> ALLOWED_CROSS_MODULE_SERVICES = loadAllowed();

    private static Set<String> loadAllowed() {
        try (InputStream in = ArchitectureTest.class.getResourceAsStream(ALLOWED_FILE)) {
            if (in == null) throw new IllegalStateException("缺少 " + ALLOWED_FILE);
            Set<String> lines = new TreeSet<>();
            for (String line : new String(in.readAllBytes(), StandardCharsets.UTF_8).split("\\R")) {
                String t = line.strip();
                if (!t.isEmpty() && !t.startsWith("#")) lines.add(t);
            }
            return lines;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    // ---------------------------------------------------------------- 工具

    private static String module(JavaClass c) {
        String p = c.getPackageName();
        if (!p.startsWith(ROOT + ".")) return "";
        String rest = p.substring(ROOT.length() + 1);
        int dot = rest.indexOf('.');
        return dot < 0 ? rest : rest.substring(0, dot);
    }

    private static boolean isLambda(JavaCodeUnit u) {
        return u.getName().startsWith("lambda$");
    }

    /** 方法本身加上编译器为它里面的 lambda 生成的 lambda$方法名$n。 */
    private static List<JavaCodeUnit> withLambdas(JavaCodeUnit m) {
        List<JavaCodeUnit> units = new ArrayList<>();
        units.add(m);
        String prefix = "lambda$" + m.getName() + "$";
        for (JavaMethod other : m.getOwner().getMethods()) {
            if (other.getName().startsWith(prefix)) units.add(other);
        }
        return units;
    }

    private static Optional<JavaMethod> resolve(JavaMethodCall call) {
        return call.getTarget().resolveMember();
    }

    private static boolean readOnly(JavaMethod m) {
        Optional<Transactional> own = m.tryGetAnnotationOfType(Transactional.class);
        if (own.isPresent()) return own.get().readOnly();
        return m.getOwner().tryGetAnnotationOfType(Transactional.class).map(Transactional::readOnly).orElse(false);
    }

    private static boolean locks(JavaMethod target) {
        if (target.isAnnotatedWith(Lock.class)) return true;
        return target.tryGetAnnotationOfType(Query.class)
                .map(q -> q.value().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").contains("for update"))
                .orElse(false);
    }

    private static String classPath(JavaClass c) {
        return c.tryGetAnnotationOfType(RequestMapping.class)
                .map(r -> r.value().length > 0 ? r.value()[0] : (r.path().length > 0 ? r.path()[0] : ""))
                .orElse("");
    }

    private static boolean isEndpoint(JavaMethod m) {
        return Stream.of(GetMapping.class, PostMapping.class, PutMapping.class, DeleteMapping.class,
                PatchMapping.class, RequestMapping.class).anyMatch(m::isAnnotatedWith);
    }

    /** 调用链最多跟几层：接口 → 服务 → 服务里的私有方法 → 再一层。层数太大，什么都能“调到”。 */
    private static final int PORTAL_MAX_DEPTH = 4;

    /** 沿调用图（含 lambda 和方法引用）找 CurrentUser.portalPartnerId()，只走本项目的类。 */
    private static boolean reachesPortalPartnerId(JavaMethod start) {
        String target = CurrentUser.class.getName();
        Set<JavaCodeUnit> seen = new HashSet<>();
        List<JavaCodeUnit> level = withLambdas(start);
        for (int depth = 0; depth < PORTAL_MAX_DEPTH && !level.isEmpty(); depth++) {
            List<JavaCodeUnit> next = new ArrayList<>();
            for (JavaCodeUnit u : level) {
                if (!seen.add(u)) continue;
                for (JavaMethodCall call : u.getMethodCallsFromSelf()) {
                    if (call.getTargetOwner().getName().equals(target) && call.getName().equals("portalPartnerId")) {
                        return true;
                    }
                    resolve(call).ifPresent(next::add);
                }
                for (JavaMethodReference ref : u.getMethodReferencesFromSelf()) {
                    if (ref.getTargetOwner().getName().equals(target) && ref.getName().equals("portalPartnerId")) {
                        return true;
                    }
                    ref.getTarget().resolveMember().ifPresent(next::add);
                }
            }
            level = new ArrayList<>();
            for (JavaCodeUnit n : next) {
                if (n.getOwner().getPackageName().startsWith(ROOT) && !seen.contains(n)) level.addAll(withLambdas(n));
            }
        }
        return false;
    }
}
