package com.cosmetic.scm.report;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

/** 泄露扫描共用：列出全部内部 GET 接口，把返回内容（含导出的 Excel）变成可查找的文字。 */
final class ApiScan {

    private static final Pattern PATH_VAR = Pattern.compile("\\{([^}/]+)}");

    private ApiScan() {
    }

    /** 门户、外部接口、公开接口和报表导出除外；带路径参数的按参数名代入，没有候选值的跳过。 */
    static Set<String> getUrls(RequestMappingHandlerMapping mappings, Map<String, List<String>> values) {
        Set<String> urls = new LinkedHashSet<>();
        mappings.getHandlerMethods().forEach((info, h) -> {
            if (!info.getMethodsCondition().getMethods().contains(RequestMethod.GET)) {
                return;
            }
            for (String p : info.getPatternValues()) {
                if (!p.startsWith("/api/") || p.startsWith("/api/portal") || p.startsWith("/api/integration")
                        || p.startsWith("/api/public") || p.startsWith("/api/reports/")) {
                    continue;
                }
                urls.addAll(expand(p, values));
            }
        });
        return urls;
    }

    static String readable(byte[] body) throws java.io.IOException {
        if (body.length > 4 && body[0] == 'P' && body[1] == 'K') {
            StringBuilder out = new StringBuilder();
            try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(body))) {
                while (z.getNextEntry() != null) {
                    out.append(new String(z.readAllBytes(), StandardCharsets.UTF_8));
                }
            }
            return out.toString();
        }
        return new String(body, StandardCharsets.UTF_8);
    }

    /** 把模式里的路径参数换成候选值；有参数没有候选值的不扫。 */
    private static List<String> expand(String pattern, Map<String, List<String>> values) {
        List<String> out = new ArrayList<>();
        out.add(pattern);
        Matcher m = PATH_VAR.matcher(pattern);
        while (m.find()) {
            String token = m.group(0);
            String name = m.group(1).split(":")[0];
            List<String> cands = values.get(name);
            if (cands == null) {
                return List.of();
            }
            List<String> next = new ArrayList<>();
            for (String u : out) {
                for (String c : cands) {
                    next.add(u.replace(token, c));
                }
            }
            out = next;
        }
        return out;
    }
}
