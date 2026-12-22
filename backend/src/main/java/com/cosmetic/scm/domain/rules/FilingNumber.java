package com.cosmetic.scm.domain.rules;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 从备案编号、注册证编号认类型和年份（《化妆品注册备案管理办法》第六十二条）。普通化妆品：省简称 + G妆网备字、
 * 国妆网备进字（省简称）、国妆网备制字（省简称），后面是四位年份和顺序号；特殊化妆品：国妆特字、国妆特进字、国妆特制字。
 * 只认得出年份，认不出具体日期。
 */
public final class FilingNumber {

    private static final Pattern GENERAL = Pattern.compile("妆网备[进制]?字(?:[(（]\\p{IsHan}{1,3}[)）]|\\p{IsHan}{1,3})?((?:19|20)\\d{2})\\d+$");

    private FilingNumber() {
    }

    /** 普通化妆品备案编号里的年份；不是规范的普通化妆品备案编号返回 null。 */
    public static Integer generalYear(String filingNo) {
        if (filingNo == null) {
            return null;
        }
        Matcher m = GENERAL.matcher(filingNo.replaceAll("\\s", ""));
        return m.find() ? Integer.valueOf(m.group(1)) : null;
    }

    public static boolean isSpecial(String filingNo) {
        return filingNo != null && filingNo.replaceAll("\\s", "").startsWith("国妆特");
    }
}
