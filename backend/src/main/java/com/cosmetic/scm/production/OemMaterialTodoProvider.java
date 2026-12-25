package com.cosmetic.scm.production;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.Role;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：受托厂手里的物料（没签收、签收和对账差异、到期对账、停止委托后没清点、销毁没有证明）。 */
@Component
@Order(72)
@RequiredArgsConstructor
public class OemMaterialTodoProvider implements TodoProvider {

    private static final String PATH = "/production?tab=consignment";

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "OEM_RECEIPT_MISSING", Set.of(Role.PRODUCTION, Role.WAREHOUSE),
            "OEM_RECEIPT_DIFF", Set.of(Role.QA, Role.QSO),
            "OEM_COUNT_DUE", Set.of(Role.WAREHOUSE, Role.QA),
            "OEM_COUNT_DIFF", Set.of(Role.QA, Role.QSO),
            "OEM_STOPPED_MATERIAL", Set.of(Role.PRODUCTION, Role.WAREHOUSE, Role.QA, Role.QSO),
            "OEM_DESTROY_PROOF", Set.of(Role.QA, Role.QSO));

    private final OemMaterialService materials;
    private final OemReceiptService receipts;
    private final OemCountService counts;
    private final OemDisposalService disposals;

    @Override
    public List<Todo> todos() {
        List<Todo> todos = new ArrayList<>();
        for (OemReceiptService.ReceiptView r : receipts.openProblems()) {
            todos.add(new Todo("OEM_RECEIPT_DIFF", "受托厂签收有差异", "danger", r.moNo(), r.batchNo(),
                    r.factoryName() + " 签收 " + r.itemName() + " 时报了差异，处理后委托单才能完工", PATH));
        }
        for (OemCountService.CountView c : counts.pending()) {
            todos.add(new Todo("OEM_COUNT_DIFF", "寄存物料对账有差异", "warn", c.countNo(), c.warehouseName(),
                    c.factoryName() + "，" + c.countedOn() + " 盘点，" + (c.diffCount() == 0 ? "有账上没有的料" : c.diffCount() + " 批数量不符"), PATH));
        }
        // 一张单好几批，合成一条
        materials.overdueReceipts().stream().collect(Collectors.groupingBy(OemReceiptService.Waiting::moNo, TreeMap::new, Collectors.toList()))
                .forEach((moNo, list) -> todos.add(new Todo("OEM_RECEIPT_MISSING", "受托厂没签收品牌供料", "warn", moNo,
                        list.get(0).batchNo() + (list.size() > 1 ? " 等 " + list.size() + " 批" : ""),
                        list.get(0).factoryName() + "，" + list.get(0).sentOn() + " 发料", PATH)));
        for (OemMaterialService.SiteView s : materials.sites()) {
            if (s.stoppedBy() != null && s.batchCount() > 0) {
                todos.add(new Todo("OEM_STOPPED_MATERIAL", "停止委托的受托厂还有物料", "danger", s.factoryName(), s.stoppedBy(),
                        s.warehouseName() + " 还有 " + s.batchCount() + " 批，要清点后退回或销毁", PATH));
            } else if (s.countDue()) {
                todos.add(new Todo("OEM_COUNT_DUE", "寄存物料该对账了", "warn", s.factoryName(), s.warehouseName(),
                        (s.lastCountOn() == null ? "还没有对过账" : "上次 " + s.lastCountOn()) + "，应在 " + s.nextCountOn() + " 前完成", PATH));
            }
        }
        for (OemDisposalService.DisposalView d : disposals.proofMissing()) {
            todos.add(new Todo("OEM_DESTROY_PROOF", "余料销毁没有证明文件", "warn", d.disposalNo(), d.factoryName(),
                    d.handledOn() + " 销毁，请上传照片或销毁证明", PATH));
        }
        return todos;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
