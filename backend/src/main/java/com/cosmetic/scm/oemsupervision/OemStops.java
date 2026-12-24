package com.cosmetic.scm.oemsupervision;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.OemChangeStatus;
import com.cosmetic.scm.master.Partner;

/**
 * 停止委托（GMP 第五十三条第二款“应当及时停止委托”，检查要点委托生产版第 10 项）的判断，下委托单和首次发料共用。
 * 静态方法只依赖仓库接口，不注入评估服务（跨模块规则见 CLAUDE.md）。
 */
public final class OemStops {

    private OemStops() {
    }

    /**
     * 生产方现在的问题：不在合格名录、许可证过期、已停止委托。发料以后才出现的不拦完工和放行（货已经做出来了），
     * 但要让登记完工和上市放行的人看到，并留在记录里。
     */
    public static List<String> problems(OemChangeRepository changes, Partner factory, LocalDate today) {
        List<String> out = new ArrayList<>();
        if (!factory.isQualified()) {
            out.add(factory.getName() + " 现在不在合格名录内");
        }
        if (factory.licenseExpired(today)) {
            out.add(factory.getName() + " 的生产许可证已于 " + factory.getLicenseExpiry() + " 过期");
        }
        changes.findFirstByFactoryIdAndStatusOrderById(factory.getId(), OemChangeStatus.STOPPED)
                .ifPresent(c -> out.add(factory.getName() + " 经评估已停止委托（" + c.getChangeNo() + "）"));
        return out;
    }

    /** 这家受托厂评估结论是停止委托、还没恢复的就拒绝：action 写“下委托单”“发料”。 */
    public static void requireNone(OemChangeRepository changes, Partner factory, String action) {
        changes.findFirstByFactoryIdAndStatusOrderById(factory.getId(), OemChangeStatus.STOPPED).ifPresent(c -> {
            throw new BizException(factory.getName() + " 经评估不再满足委托生产需要（" + c.getChangeNo() + "），已停止委托，不能" + action
                    + "。质量安全负责人重新评估后可以在“受托生产监督 → 条件变化”里签批恢复委托");
        });
    }
}
