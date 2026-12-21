package com.cosmetic.scm.report;

import java.util.ArrayList;
import java.util.List;

/** 一张导出表：标题（也是工作表名和文件名）、表头和各行。单元格只写内联字符串，不写公式（XlsxWriter 负责）。 */
public record ReportTable(String title, List<String> headers, List<List<Object>> rows) {

    /** 一行单元格，允许 null（导出为空格）。 */
    public static List<Object> row(Object... cells) {
        List<Object> out = new ArrayList<>(cells.length);
        for (Object c : cells) {
            out.add(c);
        }
        return out;
    }
}
