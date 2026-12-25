package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.dashboard.DashboardService.Todo;
import com.cosmetic.scm.dashboard.TodoProvider;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.MoType;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoChangeStatus;
import com.cosmetic.scm.domain.Role;
import com.cosmetic.scm.domain.rules.OemOrderRule;
import com.cosmetic.scm.master.MasterLookup;

import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

/** 总览待办：等审批的委托单和变更、受托厂提了异议没处理的、下单几天还没接单的。 */
@Component
@Order(916)
@RequiredArgsConstructor
public class OemOrderTodoProvider implements TodoProvider {

    private static final Map<String, Set<Role>> ROUTES = Map.of(
            "MO_APPROVAL", Set.of(Role.PRODUCTION),
            "MO_CHANGE", Set.of(Role.PRODUCTION),
            "MO_FACTORY_DISPUTE", Set.of(Role.PRODUCTION),
            "MO_FACTORY_REPLY", Set.of(Role.PRODUCTION));
    private static final String ROUTE = "/production?tab=orders";

    private final MfgOrderRepository orders;
    private final MoChangeRepository changes;
    private final MoFactoryReplyRepository replies;
    private final MasterLookup lookup;
    private final TimeProvider time;

    @Override
    public List<Todo> todos() {
        List<Todo> out = new ArrayList<>();
        List<MfgOrder> open = orders.findByStatusIn(List.of(MoStatus.PLANNED, MoStatus.ISSUED));
        Map<Long, MfgOrder> byId = open.stream().collect(Collectors.toMap(MfgOrder::getId, Function.identity()));
        open.stream().filter(m -> m.getApprovalStatus() == PoApproval.PENDING).forEach(m -> out.add(new Todo("MO_APPROVAL", "委托单待审批", "warn",
                m.getMoNo() + " " + lookup.item(m.getFgItemId()).getName(), m.getMoNo(), m.getApprovalReason() + "，下单人 " + m.getCreatedBy(), ROUTE)));
        changes.findByStatusOrderById(PoChangeStatus.PENDING).stream().filter(c -> byId.containsKey(c.getMoId())).forEach(c -> {
            MfgOrder m = byId.get(c.getMoId());
            out.add(new Todo("MO_CHANGE", "委托单变更待审批", "warn", m.getMoNo() + " " + lookup.item(m.getFgItemId()).getName(), m.getMoNo(),
                    c.text() + "，申请人 " + c.getRequestedBy(), ROUTE));
        });
        List<MfgOrder> sent = open.stream().filter(m -> m.getMoType() == MoType.OEM && m.visibleToFactory()).toList();
        Map<Long, MoFactoryReply> latest = replies.latest(sent.stream().map(MfgOrder::getId).toList());
        LocalDate today = time.today();
        for (MfgOrder m : sent) {
            MoFactoryReply last = latest.get(m.getId());
            OemOrderRule.ReplyState state = MoFactoryReply.state(m, last);
            String title = m.getMoNo() + " " + lookup.partner(m.getFactoryId()).getName();
            if (state == OemOrderRule.ReplyState.DISPUTED) {
                out.add(new Todo("MO_FACTORY_DISPUTE", "受托厂对委托单有异议", "bad", title, m.getMoNo(), last.getNote(), ROUTE));
            } else if (state != OemOrderRule.ReplyState.CONFIRMED) {
                LocalDate since = state == OemOrderRule.ReplyState.ANSWERED ? last.getHandledAt().toLocalDate() : m.sentAt().toLocalDate();
                if (OemOrderRule.replyOverdue(since, today)) {
                    out.add(new Todo("MO_FACTORY_REPLY", "受托厂还没接单", "warn", title, m.getMoNo(),
                            (m.getRevisionNo() > 1 ? "第 " + m.getRevisionNo() + " 版" : "") + since + " 起等受托厂确认；不用门户的请登记线下确认", ROUTE));
                }
            }
        }
        return out;
    }

    @Override
    public Map<String, Set<Role>> routes() {
        return ROUTES;
    }
}
