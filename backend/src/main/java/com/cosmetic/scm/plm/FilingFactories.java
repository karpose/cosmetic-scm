package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.FilingStatus;
import com.cosmetic.scm.domain.rules.RegistrationRule;
import com.cosmetic.scm.domain.rules.RegistrationRule.Coverage;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.Partner;

/**
 * 实际生产方在不在注册备案填报的生产企业里（《化妆品注册备案资料管理规定》第三十八条、第四十一条）：
 * 特殊化妆品变更完成后才能在新场地生产，普通化妆品变更完成后才能上市。下单、首次发料、上市放行、投产准备、总览和自查共用。
 * 静态方法只依赖仓库接口，不注入备案服务（跨模块规则见 CLAUDE.md）。
 */
public final class FilingFactories {

    private static final String WHERE = "请在“配方与备案 → 备案登记”办理生产企业变更；备案凭证上本来就有这家的，由质量安全负责人更正登记";

    private FilingFactories() {
    }

    /** 每条注册备案登记了哪些生产企业；没登记的不在结果里。 */
    public static Map<Long, Set<Long>> load(FilingFactoryRepository factories, Collection<Long> filingIds) {
        List<Long> ids = filingIds.stream().filter(Objects::nonNull).distinct().toList();
        return ids.isEmpty() ? Map.of() : factories.findByFilingIdInOrderById(ids).stream()
                .collect(Collectors.groupingBy(FilingFactory::getFilingId, Collectors.mapping(FilingFactory::getFactoryId, Collectors.toSet())));
    }

    /** 没有现行注册备案的返回 null（由 {@link ProductRegistrations} 判断）。 */
    public static Coverage coverage(ProductRegistrations.Status s, Map<Long, Set<Long>> listed, Long factoryId) {
        return s.filed() == null ? null : RegistrationRule.coverage(listed.get(s.filingId()), factoryId);
    }

    /** 特殊化妆品不在填报的生产企业生产的拒绝；其余返回写进审计的说明，没有问题返回空串。action 写“下生产单”“发料”。 */
    public static String requireProducible(ProductFilingRepository filings, FilingFactoryRepository factories, Item fg, Partner factory, LocalDate today, String action) {
        ProductRegistrations.Status s = ProductRegistrations.of(filings, List.of(fg.getId()), today).get(fg.getId());
        Coverage c = coverage(s, load(factories, java.util.Collections.singletonList(s.filingId())), factory.getId());
        if (c == Coverage.NOT_COVERED && s.filed().special()) {
            throw new BizException(factory.getName() + " 不在 " + fg.getName() + " 注册证 " + s.filed().filingNo() + " 填报的生产企业里，不能" + action
                    + "（特殊化妆品完成变更后方可在新场地生产）。" + WHERE);
        }
        return c == Coverage.NOT_COVERED ? "，生产方不在备案填报的生产企业里" : c == Coverage.UNKNOWN ? "，备案没有登记生产企业" : "";
    }

    /**
     * 上市放行核对。变更前已经生产的可以销售到保质期结束（第三十八条第三款），所以现行的、或者这批生产那天有效的注册备案包括这家就行；
     * 生产那天有效的那条没登记生产企业的不拦，只提醒。返回写进审计的说明，没有问题返回空串。
     */
    public static String requireReleasable(ProductFilingRepository filings, FilingFactoryRepository factories, Item fg, Partner factory, Batch b) {
        List<ProductFiling> done = filings.findByFgItemIdAndStatusOrderByIdDesc(fg.productItemId(), FilingStatus.FILED);
        ProductFiling current = ProductRegistrations.current(done).orElse(null);
        if (current == null) {
            return "";
        }
        ProductFiling then = ProductRegistrations.current(done.stream()
                .filter(f -> f.getFiledDate() == null || b.getMfgDate() == null || !f.getFiledDate().isAfter(b.getMfgDate())).toList()).orElse(current);
        Map<Long, Set<Long>> listed = load(factories, List.of(current.getId(), then.getId()));
        Coverage now = RegistrationRule.coverage(listed.get(current.getId()), factory.getId());
        Coverage before = RegistrationRule.coverage(listed.get(then.getId()), factory.getId());
        if (now == Coverage.COVERED || before == Coverage.COVERED) {
            return "";
        }
        if (now == Coverage.UNKNOWN || before == Coverage.UNKNOWN) {
            return "备案没有登记生产企业，没有核对";
        }
        throw new BizException(factory.getName() + " 不在 " + fg.getName() + " 注册备案 " + current.getFilingNo() + " 填报的生产企业里，不能上市放行"
                + "（注册备案事项变更完成后方可上市）。" + WHERE);
    }
}
