package com.cosmetic.scm.report;

import java.time.LocalDate;
import java.util.function.BiFunction;

import com.cosmetic.scm.security.Capability;

/**
 * 导出报表的扩展点：模块在自己的包里声明此类型的 Spring Bean（例子见 {@code storage.StorageReports}），
 * 即可在 {@code GET /api/reports/{key}} 导出，不用改 ReportService。
 * <ul>
 *   <li>key 不能和 ReportService 里的报表或别的 Bean 重复，重复的启动时报错。</li>
 *   <li>带金额的报表在 {@link #capability()} 声明能力，ReportService 导出前按它判断，和 REPORT_CAPABILITY 一样；
 *       用到的能力要在 {@code ReportService.DENIED_MESSAGES} 里有提示（ReportCapabilityTest 核对）。</li>
 *   <li>数据要全量（listAll 类查询），不要用页面的 Top300；超过上限报错、写审计、生成文件由 ReportService 统一处理。</li>
 *   <li>只注入本模块的服务和仓库，不注入 ReportService。</li>
 * </ul>
 */
public interface ReportDefinition {

    /** 导出地址里的 key，如 {@code env-records}。 */
    String key();

    /** 导出需要的能力；null 表示所有内部岗位都能导出。 */
    default Capability capability() {
        return null;
    }

    /** 生成整张表。from、to 是导出时选的日期范围，可能为空，空的时候用报表自己的默认范围。 */
    ReportTable build(LocalDate from, LocalDate to);

    /** 所有内部岗位都能导出的报表。 */
    static ReportDefinition of(String key, BiFunction<LocalDate, LocalDate, ReportTable> build) {
        return of(key, null, build);
    }

    /** 需要 {@code capability} 才能导出的报表。 */
    static ReportDefinition of(String key, Capability capability, BiFunction<LocalDate, LocalDate, ReportTable> build) {
        return new ReportDefinition() {
            @Override
            public String key() {
                return key;
            }

            @Override
            public Capability capability() {
                return capability;
            }

            @Override
            public ReportTable build(LocalDate from, LocalDate to) {
                return build.apply(from, to);
            }
        };
    }
}
