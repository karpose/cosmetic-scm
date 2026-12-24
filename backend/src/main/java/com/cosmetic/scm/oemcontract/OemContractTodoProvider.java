package com.cosmetic.scm.oemcontract;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：委托生产合同（检查要点第 2、8 项）。从 DashboardService 移过来，@Order 决定在总览列表里的位置（见 TodoProvider）。 */
@Component
@Order(50)
@RequiredArgsConstructor
public class OemContractTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.ofEntries(
            Map.entry("OEM_CONTRACT_APPROVE", Set.of(Role.QSO)),
            Map.entry("OEM_CONTRACT_EXPIRING", Set.of(Role.PURCHASE, Role.PRODUCTION, Role.QSO)),
            Map.entry("OEM_CONTRACT_TERMS", Set.of(Role.QSO)),
            Map.entry("OEM_CONTRACT_MISSING", Set.of(Role.PRODUCTION, Role.PURCHASE, Role.QSO)),
            Map.entry("OEM_LICENSE_SCOPE", Set.of(Role.PRODUCTION, Role.PURCHASE, Role.QSO)));

    private final OemContractService oemContracts;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        // 委托生产合同（检查要点第 8 项）
        for (com.cosmetic.scm.oemcontract.OemContractService.ContractView c : oemContracts.pendingApproval()) {
            todos.add(new Todo("OEM_CONTRACT_APPROVE", "委托生产合同待签批", "warn", c.factoryName(), c.contractNo(),
                    c.products().size() + " 个成品，" + c.validFrom() + " 至 " + c.validTo() + "，" + c.submittedBy() + " 提交", "/oem-contracts"));
        }
        for (com.cosmetic.scm.oemcontract.OemContractService.ContractView c : oemContracts.expiringSoon()) {
            todos.add(new Todo("OEM_CONTRACT_EXPIRING", "委托生产合同快到期", "warn", c.factoryName(), c.contractNo(),
                    c.validTo() + " 到期，覆盖 " + c.productNames() + "，请续签", "/oem-contracts"));
        }
        // V91 以前签批的合同缺新增的几项约定，由质量安全负责人对照原合同或补充协议确认
        for (com.cosmetic.scm.oemcontract.OemContractService.ContractView c : oemContracts.incompleteTerms()) {
            List<String> gaps = new ArrayList<>(c.missingClauses().stream().map(OemContractService.Option::label).toList());
            if (c.keeperMissing()) {
                gaps.add("物料进货查验记录由谁保存");
            }
            todos.add(new Todo("OEM_CONTRACT_TERMS", "委托生产合同约定事项没确认全", "warn", c.factoryName(), c.contractNo(),
                    "还没确认：" + String.join("、", gaps) + "。请对照原合同或补充协议补充确认", "/oem-contracts"));
        }
        for (com.cosmetic.scm.oemcontract.OemContractService.OrderCheck o : oemContracts.uncoveredOpenOrders()) {
            todos.add(new Todo("OEM_CONTRACT_MISSING", "委托单没有委托生产合同", "warn", o.fgName(), o.moNo(),
                    "受托厂 " + o.factoryName() + "，下单时没有覆盖这个成品的有效合同", "/oem-contracts?tab=orders"));
        }
        // 受托厂许可项目标注（检查要点第 2 项）：下单、签批时已拦，这里是之后改了成品类别或许可标注的
        for (com.cosmetic.scm.oemcontract.OemContractService.LicenseGap g : oemContracts.licenseGaps()) {
            boolean order = "ORDER".equals(g.kind());
            todos.add(new Todo("OEM_LICENSE_SCOPE", "受托厂许可项目没有标注生产条件", "bad", g.fgName(), g.refNo(),
                    (order ? "委托单" : "委托生产合同") + "，受托厂 " + g.factoryName() + " 的许可项目没有标注具备" + String.join("、", g.missing())
                            + "生产条件，请核对许可证，必要时停止委托", order ? "/oem-contracts?tab=orders" : "/oem-contracts"));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
