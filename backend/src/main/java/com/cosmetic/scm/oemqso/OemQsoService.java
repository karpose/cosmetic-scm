package com.cosmetic.scm.oemqso;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.PartnerKind;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.master.PartnerRepository;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OemQsoService {
    private final PartnerRepository partners;
    private final OemQsoRepository records;
    private final TimeProvider time;
    private final CurrentUser user;
    private final AuditService audit;

    public record RegisterReq(@NotBlank(message = "请填写负责人姓名") @Size(max = 64) String name,
                              @NotNull(message = "请选择任职起始日") LocalDate effectiveFrom,
                              @Size(max = 300) String note) {}
    public record VoidReq(@NotBlank(message = "请写明作废原因") @Size(max = 300) String reason) {}

    @Transactional(readOnly = true)
    public List<OemQso> list(Long partnerId) {
        return records.findByPartnerIdOrderByEffectiveFromDescIdDesc(partnerId);
    }

    private Partner lockFactory(Long id) {
        Partner factory = partners.lockById(id).orElseThrow(() -> BizException.notFound("往来单位"));
        if (factory.getKind() != PartnerKind.OEM && factory.getKind() != PartnerKind.OWN_FACTORY) {
            throw new BizException("只能为受托生产企业或自有工厂登记质量安全负责人");
        }
        return factory;
    }

    @Transactional
    public OemQso register(Long partnerId, RegisterReq req) {
        Partner factory = lockFactory(partnerId);
        if (req.name() == null || req.name().isBlank()) throw new BizException("请填写负责人姓名");
        if (req.effectiveFrom() == null) throw new BizException("请选择任职起始日");
        var history = records.findByPartnerIdAndVoidedFalseOrderByEffectiveFromDesc(partnerId);
        String ended = "";
        if (!history.isEmpty()) {
            OemQso last = history.get(0);
            if (!req.effectiveFrom().isAfter(last.getEffectiveFrom())) {
                throw new BizException("任职起始日必须晚于上一任起始日 " + last.getEffectiveFrom());
            }
            if (last.getEffectiveTo() == null || !last.getEffectiveTo().isBefore(req.effectiveFrom())) {
                last.setEffectiveTo(req.effectiveFrom().minusDays(1));
                ended = "，上一任 " + last.getName() + " 任至 " + last.getEffectiveTo();
            }
        }
        OemQso q = new OemQso();
        q.setPartnerId(partnerId);
        q.setName(req.name().strip());
        q.setEffectiveFrom(req.effectiveFrom());
        q.setNote(req.note());
        q.setCreatedAt(time.now());
        q.setCreatedBy(user.usernameOrSystem());
        records.save(q);
        audit.log("登记受托厂质量安全负责人", factory.getCode(), "登记号 " + q.getId() + "，"
                + q.getName() + " 自 " + q.getEffectiveFrom() + " 任职" + ended, req.note());
        return q;
    }

    @Transactional
    public OemQso invalidate(Long partnerId, Long id, VoidReq req) {
        Partner factory = lockFactory(partnerId);
        OemQso q = records.findByPartnerIdAndVoidedFalseOrderByEffectiveFromDesc(partnerId).stream()
                .filter(r -> r.getId().equals(id)).findFirst().orElseThrow(() -> BizException.notFound("有效任职记录"));
        if (req.reason() == null || req.reason().isBlank()) throw new BizException("请写明作废原因");
        q.setVoided(true);
        q.setVoidReason(req.reason().strip());
        q.setVoidedBy(user.usernameOrSystem());
        q.setVoidedAt(time.now());
        audit.log("作废受托厂质量安全负责人", factory.getCode(), "登记号 " + id + "，" + q.getName(), q.getVoidReason());
        return q;
    }
}
