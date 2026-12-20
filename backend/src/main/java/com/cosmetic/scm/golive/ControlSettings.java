package com.cosmetic.scm.golive;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import com.cosmetic.scm.domain.DeviationLevel;

import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * 读取 {@link ControlParam} 的生效值。构造时逐项校验，取值不合法（开关不是 true / false、天数超出范围、偏差等级拼错）
 * 直接拒绝启动并说明要改哪个环境变量，不让服务带着意外的值运行。只读，不提供修改：改参数要改部署配置并重启。
 */
@Component
public class ControlSettings {

    static final String SNAPSHOT_PREFIX = "生效值：";
    static final String DIFF_SEPARATOR = " ｜ ";
    private static final String ENTRY_SEPARATOR = "; ";

    /** value：规范化后的生效值；display：给人看的；isDefault：和默认值一致。 */
    public record ControlView(String code, String group, String label, String key, String env, String value, String display,
                              String defaultValue, String defaultDisplay, boolean isDefault, String range, String effect) {
    }

    private final Map<ControlParam, String> values = new LinkedHashMap<>();

    public ControlSettings(Environment env) {
        List<String> errors = new ArrayList<>();
        for (ControlParam p : ControlParam.values()) {
            String raw = env.getProperty(p.key(), p.defaultValue());
            try {
                values.put(p, normalize(p, raw));
            } catch (IllegalArgumentException e) {
                errors.add(p.env() + "（" + p.key() + "，" + p.label() + "）=" + raw + "：" + e.getMessage());
            }
        }
        if (!errors.isEmpty()) {
            throw new IllegalStateException("管控参数取值不合法，请修改部署配置（.env 或 application.yml）后重启：\n  " + String.join("\n  ", errors));
        }
    }

    /** 规范化并校验一个取值，不合法时抛 IllegalArgumentException，消息说明允许的取值。 */
    static String normalize(ControlParam p, String raw) {
        String v = raw == null ? "" : raw.trim();
        switch (p.kind()) {
            case SWITCH -> {
                // 和 Spring 把字符串转成 boolean 的规则一致
                return switch (v.toLowerCase(Locale.ROOT)) {
                    case "true", "on", "yes", "1" -> "true";
                    case "false", "off", "no", "0" -> "false";
                    default -> throw new IllegalArgumentException("只能填 true 或 false");
                };
            }
            case LEVEL -> {
                try {
                    return DeviationLevel.valueOf(v.toUpperCase(Locale.ROOT)).name();
                } catch (IllegalArgumentException e) {
                    throw new IllegalArgumentException("只能填 MINOR（微小）、MAJOR（重大）或 CRITICAL（严重）");
                }
            }
            default -> {
                int n;
                try {
                    n = Integer.parseInt(v);
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("要填整数，范围 " + range(p));
                }
                if (n < p.min() || n > p.max()) {
                    throw new IllegalArgumentException("超出范围 " + range(p));
                }
                return Integer.toString(n);
            }
        }
    }

    public String value(ControlParam p) {
        return values.get(p);
    }

    public List<ControlView> current() {
        return values.entrySet().stream().map(e -> {
            ControlParam p = e.getKey();
            String v = e.getValue();
            return new ControlView(p.name(), p.group(), p.label(), p.key(), p.env(), v, display(p, v), p.defaultValue(),
                    display(p, p.defaultValue()), v.equals(p.defaultValue()), p.kind() == ControlParam.Kind.SWITCH
                            || p.kind() == ControlParam.Kind.LEVEL ? "" : range(p), p.effect());
        }).toList();
    }

    /** 写进审计的快照：去掉 scm. 前缀的参数名=值，按清单顺序。 */
    public String snapshot() {
        List<String> parts = new ArrayList<>();
        values.forEach((p, v) -> parts.add(shortKey(p) + "=" + v));
        return String.join(ENTRY_SEPARATOR, parts);
    }

    /** 从审计内容里取回快照；不是这个格式的返回空 Map。 */
    static Map<String, String> parseSnapshot(String detail) {
        Map<String, String> m = new LinkedHashMap<>();
        if (detail == null || !detail.startsWith(SNAPSHOT_PREFIX)) {
            return m;
        }
        String body = detail.substring(SNAPSHOT_PREFIX.length());
        int cut = body.indexOf(DIFF_SEPARATOR);
        if (cut >= 0) {
            body = body.substring(0, cut);
        }
        for (String part : body.split(ENTRY_SEPARATOR)) {
            int eq = part.indexOf('=');
            if (eq > 0) {
                m.put(part.substring(0, eq).trim(), part.substring(eq + 1).trim());
            }
        }
        return m;
    }

    /** 和上次记录相比改了哪些，没改返回空列表。上次没记录过的参数按“未记录”列出。 */
    List<String> changesSince(Map<String, String> previous) {
        List<String> out = new ArrayList<>();
        values.forEach((p, v) -> {
            String old = previous.get(shortKey(p));
            if (!v.equals(old)) {
                out.add(p.label() + "（" + shortKey(p) + "）" + (old == null ? "未记录" : display(p, old)) + " → " + display(p, v));
            }
        });
        return out;
    }

    static String shortKey(ControlParam p) {
        return p.key().startsWith("scm.") ? p.key().substring(4) : p.key();
    }

    static String display(ControlParam p, String v) {
        return switch (p.kind()) {
            case SWITCH -> "true".equals(v) ? "打开" : "false".equals(v) ? "关闭" : v;
            case DAYS -> v + " 天";
            case HOURS -> v + " 小时";
            case MONTHS -> v + " 个月";
            case LEVEL -> {
                try {
                    yield DeviationLevel.valueOf(v).getLabel();
                } catch (IllegalArgumentException e) {
                    yield v;
                }
            }
        };
    }

    private static String range(ControlParam p) {
        String unit = switch (p.kind()) {
            case DAYS -> " 天";
            case HOURS -> " 小时";
            case MONTHS -> " 个月";
            default -> "";
        };
        return p.min() + "–" + p.max() + unit;
    }
}
