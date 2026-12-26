package com.cosmetic.scm.domain.rules;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 采购申请满足了多少。申请和采购行之间只记“占多少”，采购单之后取消、关闭、改数量，都按采购行现在的数量重新分：
 * 同一采购行被几个申请占用时，先关联的先算。这样采购单没买成时，申请自动回到待下单，不用人去改。
 */
public final class RequestFill {

    private RequestFill() {
    }

    /** 申请行占了采购行多少。 */
    public record Link(Long id, Long poLineId, BigDecimal qty) {
    }

    /** 采购行现在能给申请的数量：ordered 是还算数的订购数量，received 是已经收到的。 */
    public record Supply(BigDecimal ordered, BigDecimal received) {
    }

    /** 分给一条关联的数量。 */
    public record Share(BigDecimal ordered, BigDecimal received) {
    }

    /**
     * 采购行还算数的数量。取消的不算；提前关闭的只算收到的；其他按订购数量，超收的按实收。
     *
     * @param cancelled 采购单已取消（含审批退回）
     * @param closed    采购单没收齐就关闭
     */
    public static Supply supply(BigDecimal qty, BigDecimal received, boolean cancelled, boolean closed) {
        return new Supply(cancelled ? BigDecimal.ZERO : closed ? received : qty.max(received), cancelled ? BigDecimal.ZERO : received);
    }

    /** 按关联的先后分配。links 要包括这些采购行上的全部关联，否则会多分。 */
    public static Map<Long, Share> allocate(List<Link> links, Map<Long, Supply> supplies) {
        Map<Long, BigDecimal> ordered = new HashMap<>();
        Map<Long, BigDecimal> received = new HashMap<>();
        supplies.forEach((line, s) -> {
            ordered.put(line, s.ordered());
            received.put(line, s.received());
        });
        List<Link> sorted = new ArrayList<>(links);
        sorted.sort(java.util.Comparator.comparing(Link::id));
        Map<Long, Share> out = new HashMap<>();
        for (Link l : sorted) {
            out.put(l.id(), new Share(take(ordered, l), take(received, l)));
        }
        return out;
    }

    /** 几行申请合成一行采购时，按给的顺序分，前面的先满足；多订的不归任何申请。 */
    public static List<BigDecimal> split(List<BigDecimal> remaining, BigDecimal orderQty) {
        List<BigDecimal> out = new ArrayList<>();
        BigDecimal left = orderQty;
        for (BigDecimal r : remaining) {
            BigDecimal part = r.min(left);
            out.add(part);
            left = left.subtract(part);
        }
        return out;
    }

    private static BigDecimal take(Map<Long, BigDecimal> pool, Link l) {
        BigDecimal left = pool.getOrDefault(l.poLineId(), BigDecimal.ZERO);
        BigDecimal part = left.min(l.qty());
        pool.put(l.poLineId(), left.subtract(part));
        return part;
    }
}
