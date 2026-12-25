package com.cosmetic.scm.golive;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.ClassPathResource;
import org.springframework.mock.env.MockEnvironment;

/** 管控参数清单：取值校验、快照比对，以及清单和 @Value 默认值、application.yml、compose、.env.example 一致。 */
class ControlSettingsTest {

    /** 这几类前缀下的 @Value 参数都要登记进 ControlParam，新增了忘登记会在这里失败。 */
    private static final List<String> CONTROLLED_PREFIXES = List.of("scm.oem.", "scm.recall.", "scm.retain.", "scm.records.", "scm.qso.", "scm.return.", "scm.storage-env.",
            "scm.transport.", "scm.compliance.", "scm.change.", "scm.label.");

    @Test
    void defaultsAreUsedWhenNothingIsConfigured() {
        ControlSettings s = new ControlSettings(new MockEnvironment());
        assertThat(s.current()).hasSize(ControlParam.values().length).allMatch(ControlSettings.ControlView::isDefault);
        assertThat(s.value(ControlParam.OEM_SUPERVISION_INTERVAL)).isEqualTo("90");
        assertThat(s.current().stream().filter(v -> v.code().equals("STORAGE_DEVIATION_LEVEL")).findFirst().orElseThrow().display())
                .isEqualTo("微小偏差");
    }

    @Test
    void valuesAreNormalizedAndShownAsChanged() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("scm.oem.require-contract-for-order", " ON ")
                .withProperty("scm.transport.deviation-level", "major")
                .withProperty("scm.oem.supervision-interval-days", "60");
        ControlSettings s = new ControlSettings(env);
        assertThat(s.value(ControlParam.OEM_REQUIRE_CONTRACT)).isEqualTo("true");
        assertThat(s.value(ControlParam.TRANSPORT_DEVIATION_LEVEL)).isEqualTo("MAJOR");
        var view = s.current().stream().filter(v -> v.code().equals("OEM_SUPERVISION_INTERVAL")).findFirst().orElseThrow();
        assertThat(view.isDefault()).isFalse();
        assertThat(view.display()).isEqualTo("60 天");
        assertThat(view.defaultDisplay()).isEqualTo("90 天");
        assertThat(view.range()).isEqualTo("1–3650 天");
    }

    @Test
    void invalidValuesStopStartupAndNameEveryBadVariable() {
        MockEnvironment env = new MockEnvironment()
                .withProperty("scm.oem.require-spec-ack-for-issue", "是")
                .withProperty("scm.oem.supervision-interval-days", "0")
                .withProperty("scm.recall.drill-interval-months", "十二")
                .withProperty("scm.storage-env.excursion-deviation-level", "MID");
        assertThatThrownBy(() -> new ControlSettings(env)).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("SCM_OEM_REQUIRE_SPEC_ACK_FOR_ISSUE").hasMessageContaining("只能填 true 或 false")
                .hasMessageContaining("SCM_OEM_SUPERVISION_INTERVAL_DAYS").hasMessageContaining("超出范围 1–3650 天")
                .hasMessageContaining("SCM_RECALL_DRILL_INTERVAL_MONTHS").hasMessageContaining("要填整数")
                .hasMessageContaining("SCM_STORAGE_ENV_EXCURSION_DEVIATION_LEVEL").hasMessageContaining("MINOR");
        // 运输登记期限可以是 0 天（当天就要登记）
        assertThat(new ControlSettings(new MockEnvironment().withProperty("scm.transport.record-grace-days", "0"))
                .value(ControlParam.TRANSPORT_GRACE_DAYS)).isEqualTo("0");
    }

    @Test
    void snapshotRoundTripsAndListsChanges() {
        ControlSettings before = new ControlSettings(new MockEnvironment());
        String detail = ControlSettings.SNAPSHOT_PREFIX + before.snapshot() + ControlSettings.DIFF_SEPARATOR + "首次记录";
        assertThat(detail.length()).isLessThan(4000);   // 审计 detail 列 4000 字（V79）
        Map<String, String> prev = ControlSettings.parseSnapshot(detail);
        assertThat(prev).hasSize(ControlParam.values().length);
        assertThat(before.changesSince(prev)).isEmpty();

        ControlSettings after = new ControlSettings(new MockEnvironment()
                .withProperty("scm.oem.require-qso-review-for-release", "true")
                .withProperty("scm.storage-env.excursion-merge-hours", "12"));
        assertThat(after.changesSince(prev)).containsExactly(
                "受托方质量安全负责人审核后才能上市放行（oem.require-qso-review-for-release）关闭 → 打开",
                "温湿度超限合并间隔（storage-env.excursion-merge-hours）24 小时 → 12 小时");

        // 上次没记过的参数（比如以后新加的）按“未记录”列出；格式不对的旧内容当没记录
        Map<String, String> partial = new HashMap<>(prev);
        partial.remove("transport.record-grace-days");
        assertThat(before.changesSince(partial)).containsExactly("运输记录登记期限（transport.record-grace-days）未记录 → 3 天");
        assertThat(ControlSettings.parseSnapshot("随便写的")).isEmpty();
    }

    @Test
    void registryMatchesValueDefaultsInCode() throws IOException {
        Pattern p = Pattern.compile("@(?:[\\w.]+\\.)?Value\\(\"\\$\\{(scm\\.[^:}]+)(?::([^}]*))?}\"\\)");
        Map<String, String> byKey = new HashMap<>();
        Map<String, ControlParam> registry = new HashMap<>();
        for (ControlParam c : ControlParam.values()) {
            registry.put(c.key(), c);
        }
        try (Stream<Path> files = Files.walk(Path.of("src/main/java"))) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java")).toList()) {
                Matcher m = p.matcher(Files.readString(f, StandardCharsets.UTF_8));
                while (m.find()) {
                    String key = m.group(1);
                    if (CONTROLLED_PREFIXES.stream().noneMatch(key::startsWith)) {
                        continue;
                    }
                    assertThat(registry).as("%s 里的 %s 没有登记进 ControlParam", f.getFileName(), key).containsKey(key);
                    assertThat(m.group(2)).as("%s 里 %s 的默认值", f.getFileName(), key).isEqualTo(registry.get(key).defaultValue());
                    byKey.put(key, m.group(2));
                }
            }
        }
        assertThat(byKey.keySet()).as("每个登记的参数都有代码在用").containsExactlyInAnyOrderElementsOf(registry.keySet());
    }

    @Test
    void deploymentFilesDeclareEveryParameter() throws IOException {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new ClassPathResource("application.yml"));
        Properties app = yaml.getObject();
        String compose = Files.readString(Path.of("../docker-compose.yml"), StandardCharsets.UTF_8);
        String envExample = Files.readString(Path.of("../.env.example"), StandardCharsets.UTF_8);
        for (ControlParam c : ControlParam.values()) {
            assertThat(app.getProperty(c.key())).as("application.yml 的 %s", c.key())
                    .isEqualTo("${" + c.env() + ":" + c.defaultValue() + "}");
            assertThat(compose).as("docker-compose.yml 的 %s", c.env())
                    .contains(c.env() + ": ${" + c.env() + ":-" + c.defaultValue() + "}");
            assertThat(envExample).as(".env.example 的 %s", c.env()).containsPattern("(?m)^" + c.env() + "=" + c.defaultValue() + "$");
        }
    }
}
