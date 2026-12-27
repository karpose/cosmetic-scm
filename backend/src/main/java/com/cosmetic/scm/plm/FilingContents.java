package com.cosmetic.scm.plm;

import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.FilingApplyKind;
import com.cosmetic.scm.domain.FilingChangeItem;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.security.FormulaAccess;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 一条注册备案的内容：变更哪些事项、填报哪些生产企业。由 FilingService 在它的事务里调用。 */
@Component
@RequiredArgsConstructor
public class FilingContents {

    private final FilingChangeRepository changes;
    private final FilingFactoryRepository factories;
    private final PartnerRepository partners;

    /** 只认该版本的首次办理或明确包含配方的变更，延续和其他事项不能替代。 */
    boolean coversFormula(ProductFiling f) {
        return f.getApplyKind() == FilingApplyKind.INITIAL || (f.getApplyKind() == FilingApplyKind.CHANGE
                && changes.existsByFilingIdAndChangeItem(f.getId(), FilingChangeItem.FORMULA));
    }

    public record ChangeReq(@NotNull(message = "请选择变更事项") FilingChangeItem item,
                            @NotBlank(message = "请写明每个事项从什么改成什么") @Size(max = 500) String detail) {
    }

    /** detail 可能写到配方，不能看配方的人看不到。 */
    public record ChangeView(FilingChangeItem item, String itemLabel, String basis, String detail) {
    }

    /** changed：登记以后主数据里的名称或地址变了，要办理企业信息变更。 */
    public record FactoryView(Long factoryId, String name, String address, String licenseNo, boolean changed) {
    }

    public record ItemOption(FilingChangeItem item, String label, String basis, String materials) {
    }

    static List<ItemOption> options() {
        return Arrays.stream(FilingChangeItem.values()).map(i -> new ItemOption(i, i.getLabel(), i.getBasis(), i.getMaterials())).toList();
    }

    void saveChanges(Long filingId, List<ChangeReq> list) {
        if (list.stream().map(ChangeReq::item).distinct().count() != list.size()) {
            throw new BizException("同一个变更事项只填一行");
        }
        changes.deleteByFilingId(filingId);
        for (ChangeReq r : list) {
            FilingChange c = new FilingChange();
            c.setFilingId(filingId);
            c.setChangeItem(r.item());
            c.setDetail(r.detail().trim());
            changes.save(c);
        }
    }

    /** 整批换成这些生产企业，返回名称。 */
    String saveFactories(Long filingId, List<Long> factoryIds) {
        List<Partner> list = partners.findAllById(factoryIds.stream().filter(Objects::nonNull).distinct().toList());
        if (list.isEmpty() || list.size() != factoryIds.stream().distinct().count()) {
            throw new BizException("请选择注册备案填报的生产企业");
        }
        factories.deleteByFilingId(filingId);
        for (Partner p : list) {
            if (p.getKind() != PartnerKind.OEM && p.getKind() != PartnerKind.OWN_FACTORY) {
                throw new BizException(p.getName() + " 不是生产方，请选择受托生产企业或自有工厂");
            }
            FilingFactory f = new FilingFactory();
            f.setFilingId(filingId);
            f.setFactoryId(p.getId());
            f.setName(p.getName());
            f.setAddress(p.getAddress());
            f.setLicenseNo(p.getLicenseNo());
            factories.save(f);
        }
        return list.stream().map(Partner::getName).collect(Collectors.joining("、"));
    }

    /** 这次没有改生产企业的，完成时沿用原来那条登记的。 */
    void inheritFactories(Long filingId, Long baseId) {
        if (!factories.findByFilingIdInOrderById(List.of(filingId)).isEmpty()) {
            return;
        }
        for (FilingFactory o : factories.findByFilingIdInOrderById(List.of(baseId))) {
            FilingFactory f = new FilingFactory();
            f.setFilingId(filingId);
            f.setFactoryId(o.getFactoryId());
            f.setName(o.getName());
            f.setAddress(o.getAddress());
            f.setLicenseNo(o.getLicenseNo());
            factories.save(f);
        }
    }

    boolean changesFactory(Long filingId) {
        return changes.findByFilingIdInOrderById(List.of(filingId)).stream().anyMatch(c -> c.getChangeItem() == FilingChangeItem.FACTORY);
    }

    void clearFactories(Long filingId) {
        factories.deleteByFilingId(filingId);
    }

    String factoryNames(Long filingId) {
        return factories.findByFilingIdInOrderById(List.of(filingId)).stream().map(FilingFactory::getName).collect(Collectors.joining("、"));
    }

    Map<Long, List<ChangeView>> changesOf(Collection<Long> filingIds) {
        boolean hidden = FormulaAccess.hidden();
        return changes.findByFilingIdInOrderById(filingIds).stream().collect(Collectors.groupingBy(FilingChange::getFilingId, Collectors.mapping(
                c -> new ChangeView(c.getChangeItem(), c.getChangeItem().getLabel(), c.getChangeItem().getBasis(), hidden ? null : c.getDetail()), Collectors.toList())));
    }

    Map<Long, List<FactoryView>> factoriesOf(Collection<Long> filingIds) {
        List<FilingFactory> list = factories.findByFilingIdInOrderById(filingIds);
        Map<Long, Partner> now = partners.findAllById(list.stream().map(FilingFactory::getFactoryId).distinct().toList()).stream()
                .collect(Collectors.toMap(Partner::getId, Function.identity()));
        return list.stream().collect(Collectors.groupingBy(FilingFactory::getFilingId, Collectors.mapping(f -> {
            Partner p = now.get(f.getFactoryId());
            boolean changed = !Objects.equals(p.getName(), f.getName()) || !Objects.equals(p.getAddress(), f.getAddress());
            return new FactoryView(f.getFactoryId(), f.getName(), f.getAddress(), f.getLicenseNo(), changed);
        }, Collectors.toList())));
    }
}
