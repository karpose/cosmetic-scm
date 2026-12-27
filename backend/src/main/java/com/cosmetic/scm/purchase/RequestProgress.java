package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.RequestStatus;
import com.cosmetic.scm.domain.rules.RequestFill;

import org.springframework.stereotype.Component;

/**
 * 采购申请下了多少单、到了多少货，都从关联的采购单算，不另存。只依赖仓库接口；申请页面、采购单、补货建议和总览共用。
 */
@Component
@RequiredArgsConstructor
public class RequestProgress {

    static final List<RequestStatus> OPEN = List.of(RequestStatus.PENDING, RequestStatus.APPROVED);

    private final PurchaseRequestRepository requests;
    private final PurchaseRequestLineRepository lines;
    private final PurchaseRequestOrderRepository links;
    private final PurchaseOrderRepository orders;
    private final PoLineRepository poLines;
    private final TimeProvider time;

    /** 一行申请在一张采购单上的份额。 */
    record Share(PurchaseOrder po, BigDecimal ordered, BigDecimal received) {
    }

    /** 每行申请的份额，没下过单的没有。 */
    Map<Long, List<Share>> shares(Collection<Long> requestLineIds) {
        List<PurchaseRequestOrder> own = requestLineIds.isEmpty() ? List.of() : links.findByRequestLineIdIn(requestLineIds);
        if (own.isEmpty()) {
            return Map.of();
        }
        // 同一采购行上别的申请占的也要算进来
        List<Long> poLineIds = own.stream().map(PurchaseRequestOrder::getPoLineId).distinct().toList();
        List<PurchaseRequestOrder> all = links.findByPoLineIdInOrderById(poLineIds);
        Map<Long, PurchaseOrder> pos = orders.findAllById(own.stream().map(PurchaseRequestOrder::getPoId).distinct().toList()).stream()
                .collect(Collectors.toMap(PurchaseOrder::getId, Function.identity()));
        Map<Long, RequestFill.Supply> supplies = poLines.findAllById(poLineIds).stream()
                .collect(Collectors.toMap(PoLine::getId, l -> supply(pos.get(l.getPoId()), l)));
        Map<Long, RequestFill.Share> shares = RequestFill.allocate(
                all.stream().map(o -> new RequestFill.Link(o.getId(), o.getPoLineId(), o.getQty())).toList(), supplies);
        Map<Long, List<Share>> out = new HashMap<>();
        own.stream().sorted(java.util.Comparator.comparing(PurchaseRequestOrder::getId)).forEach(o -> {
            RequestFill.Share s = shares.get(o.getId());
            out.computeIfAbsent(o.getRequestLineId(), k -> new ArrayList<>()).add(new Share(pos.get(o.getPoId()), s.ordered(), s.received()));
        });
        return out;
    }

    static RequestFill.Supply supply(PurchaseOrder po, PoLine line) {
        return RequestFill.supply(line.getQty(), line.getReceivedQty(), po.getStatus() == PoStatus.CANCELLED, po.getStatus() == PoStatus.CLOSED);
    }

    static BigDecimal ordered(List<Share> shares) {
        return shares == null ? BigDecimal.ZERO : shares.stream().map(Share::ordered).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static BigDecimal received(List<Share> shares) {
        return shares == null ? BigDecimal.ZERO : shares.stream().map(Share::received).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** 每行还没下单的数量。 */
    public Map<Long, BigDecimal> remaining(Collection<PurchaseRequestLine> of) {
        Map<Long, List<Share>> shares = shares(of.stream().map(PurchaseRequestLine::getId).toList());
        return of.stream().collect(Collectors.toMap(PurchaseRequestLine::getId, l -> l.getQty().subtract(ordered(shares.get(l.getId()))).max(BigDecimal.ZERO)));
    }

    /** 已经申请、还没下采购单的数量，按物料合计。待批准的也算：不算的话补货建议会再建议买一次。 */
    public Map<Long, BigDecimal> waitingByItem() {
        List<PurchaseRequest> open = requests.findByStatusInOrderById(OPEN);
        if (open.isEmpty()) {
            return Map.of();
        }
        List<PurchaseRequestLine> own = lines.findByRequestIdInOrderByRequestIdAscLineNoAsc(open.stream().map(PurchaseRequest::getId).toList());
        Map<Long, BigDecimal> left = remaining(own);
        Map<Long, BigDecimal> out = new HashMap<>();
        own.forEach(l -> out.merge(l.getItemId(), left.get(l.getId()), BigDecimal::add));
        return out;
    }

    /** 采购单收货以后，申请的料都到齐的标成已到齐。调用前已经锁了采购单，锁顺序是采购单 → 申请。 */
    public void settle(Long poId) {
        for (Long id : links.findRequestIdsByPoId(poId)) {
            PurchaseRequest r = requests.lockById(id).orElseThrow();
            if (r.getStatus() != RequestStatus.APPROVED) {
                continue;
            }
            List<PurchaseRequestLine> own = lines.findByRequestIdInOrderByRequestIdAscLineNoAsc(List.of(id));
            Map<Long, List<Share>> shares = shares(own.stream().map(PurchaseRequestLine::getId).toList());
            if (own.stream().allMatch(l -> received(shares.get(l.getId())).compareTo(l.getQty()) >= 0)) {
                r.setStatus(RequestStatus.DONE);
                r.setDoneAt(time.now());
                requests.save(r);
            }
        }
    }

    /** 采购单对应的申请单号。 */
    Map<Long, List<String>> requestNos(Collection<Long> poIds) {
        return poIds.isEmpty() ? Map.of() : links.findRequestNos(poIds).stream()
                .collect(Collectors.groupingBy(x -> (Long) x[0], Collectors.mapping(x -> (String) x[1], Collectors.toList())));
    }
}
