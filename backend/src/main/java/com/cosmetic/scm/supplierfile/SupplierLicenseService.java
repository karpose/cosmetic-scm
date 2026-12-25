package com.cosmetic.scm.supplierfile;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.domain.SupplierLicenseType;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 物料供应商的多种证照，各管各的有效期。主数据上的那份资质照旧（过期不能下单），这里登记其余的；
 * 标了“下单必需”的过期后不能下单，没有开关，其他的只提醒。内容不能改：换证另登一份，录错的写原因作废。
 */
@Service
@RequiredArgsConstructor
public class SupplierLicenseService {

    /** 到期前多少天提醒，和主数据资质的提醒一致。 */
    public static final int EXPIRY_WARN_DAYS = 60;

    private final SupplierLicenseRepository licenses;
    private final PartnerRepository partners;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record Option(String code, String label) {
    }

    public record CreateReq(@NotNull(message = "请选择供应商") Long supplierId, @NotNull(message = "请选择证照种类") SupplierLicenseType licenseType,
                            @NotBlank(message = "请填写证照编号") @Size(max = 100, message = "证照编号最多 100 个字") String licenseNo,
                            @Size(max = 300, message = "许可范围最多 300 个字") String scopeText, LocalDate issuedOn, LocalDate expiresOn, boolean required) {
    }

    /** 换证：种类和是否必需沿用旧的。 */
    public record RenewReq(@NotBlank(message = "请填写新证照编号") @Size(max = 100, message = "证照编号最多 100 个字") String licenseNo,
                           @Size(max = 300, message = "许可范围最多 300 个字") String scopeText, LocalDate issuedOn, LocalDate expiresOn) {
    }

    public record VoidReq(@NotBlank(message = "请写明作废原因") @Size(max = 300, message = "作废原因最多 300 个字") String reason) {
    }

    /** main 是主数据上的那份资质，没有 id。state：OK / EXPIRING / EXPIRED / LONG_TERM / REPLACED / VOIDED。 */
    public record LicenseView(Long id, boolean main, Long supplierId, String supplierName, SupplierLicenseType licenseType, String typeLabel, String licenseNo,
                              String scopeText, LocalDate issuedOn, LocalDate expiresOn, boolean required, String state, String stateLabel, Long daysLeft,
                              String replacedByNo, String createdBy, LocalDateTime createdAt, String voidedBy, LocalDateTime voidedAt, String voidReason) {
    }

    public record Overview(List<LicenseView> licenses, List<Option> types) {
    }

    @Transactional(readOnly = true)
    public Overview overview() {
        return new Overview(listAll(), Arrays.stream(SupplierLicenseType.values()).map(t -> new Option(t.name(), t.getLabel())).toList());
    }

    /** 全部证照：在用的在前，按到期日排；含主数据上的那份。量不大（每家几份），不分页。 */
    @Transactional(readOnly = true)
    public List<LicenseView> listAll() {
        List<SupplierLicense> all = licenses.findAllByOrderByIdDesc();
        Map<Long, SupplierLicense> byId = all.stream().collect(Collectors.toMap(SupplierLicense::getId, Function.identity()));
        Map<Long, Partner> pm = lookup.partnerMap();
        List<LicenseView> out = new ArrayList<>();
        for (Partner p : pm.values()) {
            if (p.getKind() == PartnerKind.SUPPLIER && p.getLicenseNo() != null && !p.getLicenseNo().isBlank()) {
                State s = state(p.getLicenseExpiry());
                out.add(new LicenseView(null, true, p.getId(), p.getName(), null, "主数据登记的资质", p.getLicenseNo(), null, null, p.getLicenseExpiry(), true,
                        s.code(), s.label(), s.daysLeft(), null, null, null, null, null, null));
            }
        }
        all.forEach(l -> out.add(view(l, pm.get(l.getSupplierId()), byId.get(l.getReplacedById()))));
        out.sort(Comparator.comparing((LicenseView v) -> "REPLACED".equals(v.state()) || "VOIDED".equals(v.state()))
                .thenComparing(LicenseView::expiresOn, Comparator.nullsLast(Comparator.naturalOrder())).thenComparing(LicenseView::supplierName));
        return out;
    }

    /** 在用的证照里已过期和 60 天内到期的，不含主数据上的（总览另有提醒）。 */
    @Transactional(readOnly = true)
    public List<LicenseView> due() {
        Map<Long, Partner> pm = lookup.partnerMap();
        LocalDate limit = time.today().plusDays(EXPIRY_WARN_DAYS);
        return licenses.findCurrent().stream().filter(l -> l.getExpiresOn() != null && !l.getExpiresOn().isAfter(limit))
                .map(l -> view(l, pm.get(l.getSupplierId()), null)).sorted(Comparator.comparing(LicenseView::expiresOn)).toList();
    }

    @LocksFirst
    @Transactional
    public LicenseView create(CreateReq req) {
        Partner s = partners.lockById(req.supplierId()).orElseThrow(() -> BizException.notFound("供应商"));
        if (s.getKind() != PartnerKind.SUPPLIER) {
            throw new BizException(s.getName() + " 不是物料供应商");
        }
        String no = req.licenseNo().trim();
        if (licenses.findCurrentOf(List.of(s.getId())).stream().anyMatch(l -> l.getLicenseType() == req.licenseType() && l.getLicenseNo().equals(no))) {
            throw new BizException(s.getName() + " 已经登记过这份" + req.licenseType().getLabel() + "，换证请在原来那份上登记");
        }
        SupplierLicense l = add(s, req.licenseType(), no, req.scopeText(), req.issuedOn(), req.expiresOn(), req.required());
        audit.log("登记供应商证照", s.getCode(), describe(s, l) + (l.isRequired() ? "，下单必需" : ""));
        return view(l, s, null);
    }

    @LocksFirst
    @Transactional
    public LicenseView renew(Long id, RenewReq req) {
        SupplierLicense old = lockCurrent(id, "换证");
        if (old.getExpiresOn() != null && req.expiresOn() != null && !req.expiresOn().isAfter(old.getExpiresOn())) {
            throw new BizException("新证照的有效期要晚于原来的 " + old.getExpiresOn());
        }
        Partner s = lookup.partner(old.getSupplierId());
        SupplierLicense l = add(s, old.getLicenseType(), req.licenseNo().trim(), req.scopeText(), req.issuedOn(), req.expiresOn(), old.isRequired());
        old.setReplacedById(l.getId());
        licenses.save(old);
        audit.log("供应商证照换证", s.getCode(), "原来：" + describe(s, old) + "；换成：" + describe(s, l));
        return view(l, s, null);
    }

    @LocksFirst
    @Transactional
    public LicenseView voidLicense(Long id, VoidReq req) {
        SupplierLicense l = lockCurrent(id, "作废");
        l.setVoidedBy(currentUser.usernameOrSystem());
        l.setVoidedAt(time.now());
        l.setVoidReason(req.reason().trim());
        licenses.save(l);
        Partner s = lookup.partner(l.getSupplierId());
        audit.log("作废供应商证照", s.getCode(), describe(s, l), l.getVoidReason());
        return view(l, s, null);
    }

    private SupplierLicense lockCurrent(Long id, String action) {
        SupplierLicense l = licenses.lockById(id).orElseThrow(() -> BizException.notFound("供应商证照"));
        if (l.getReplacedById() != null || l.getVoidedAt() != null) {
            throw new BizException("这份证照" + (l.getVoidedAt() != null ? "已作废" : "已经换证") + "，不能" + action);
        }
        return l;
    }

    private SupplierLicense add(Partner s, SupplierLicenseType type, String no, String scope, LocalDate issued, LocalDate expires, boolean required) {
        if (issued != null && issued.isAfter(time.today())) {
            throw new BizException("发证日期不能晚于今天");
        }
        if (issued != null && expires != null && !expires.isAfter(issued)) {
            throw new BizException("有效期要晚于发证日期");
        }
        SupplierLicense l = new SupplierLicense();
        l.setSupplierId(s.getId());
        l.setLicenseType(type);
        l.setLicenseNo(no);
        l.setScopeText(SupplierContractService.blankToNull(scope));
        l.setIssuedOn(issued);
        l.setExpiresOn(expires);
        l.setRequired(required);
        l.setCreatedBy(currentUser.usernameOrSystem());
        l.setCreatedAt(time.now());
        return licenses.save(l);
    }

    private static String describe(Partner s, SupplierLicense l) {
        return s.getName() + " " + l.getLicenseType().getLabel() + " " + l.getLicenseNo() + "，" + (l.getExpiresOn() == null ? "长期有效" : "有效期至 " + l.getExpiresOn());
    }

    private record State(String code, String label, Long daysLeft) {
    }

    private State state(LocalDate expires) {
        if (expires == null) {
            return new State("LONG_TERM", "长期有效", null);
        }
        long days = ChronoUnit.DAYS.between(time.today(), expires);
        return days < 0 ? new State("EXPIRED", "已过期", days) : days <= EXPIRY_WARN_DAYS ? new State("EXPIRING", days + " 天后到期", days) : new State("OK", "有效", days);
    }

    private LicenseView view(SupplierLicense l, Partner s, SupplierLicense next) {
        State st = l.getVoidedAt() != null ? new State("VOIDED", "已作废", null) : l.getReplacedById() != null ? new State("REPLACED", "已换证", null) : state(l.getExpiresOn());
        return new LicenseView(l.getId(), false, l.getSupplierId(), s.getName(), l.getLicenseType(), l.getLicenseType().getLabel(), l.getLicenseNo(), l.getScopeText(),
                l.getIssuedOn(), l.getExpiresOn(), l.isRequired(), st.code(), st.label(), st.daysLeft(), next == null ? null : next.getLicenseNo(),
                l.getCreatedBy(), l.getCreatedAt(), l.getVoidedBy(), l.getVoidedAt(), l.getVoidReason());
    }
}
