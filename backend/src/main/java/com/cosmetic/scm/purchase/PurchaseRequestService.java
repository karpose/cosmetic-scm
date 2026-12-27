package com.cosmetic.scm.purchase;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.DocNoService;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.Qty;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.MoStatus;
import com.cosmetic.scm.domain.PoApproval;
import com.cosmetic.scm.domain.PoStatus;
import com.cosmetic.scm.domain.RequestStatus;
import com.cosmetic.scm.domain.rules.RequestFill;
import com.cosmetic.scm.master.Item;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.master.Partner;
import com.cosmetic.scm.production.MfgOrder;
import com.cosmetic.scm.production.MfgOrderRepository;
import com.cosmetic.scm.purchase.PurchaseService.CreatePoReq;
import com.cosmetic.scm.purchase.PurchaseService.PoLineReq;
import com.cosmetic.scm.purchase.PurchaseService.PoLineView;
import com.cosmetic.scm.purchase.PurchaseService.PoView;
import com.cosmetic.scm.purchase.RequestProgress.Share;
import com.cosmetic.scm.security.CurrentUser;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 采购申请：生产、仓库、质量等部门提出要买什么料，采购批准后转成采购单，下了多少、到了多少都能查到。
 * 申请只说要什么，不定供应商和价格；花不花这笔钱由采购单审批管（{@link PoApprovals}）。采购也可以不经申请直接下单。
 */
@Service
@RequiredArgsConstructor
public class PurchaseRequestService {

    private final PurchaseRequestRepository requests;
    private final PurchaseRequestLineRepository lines;
    private final PurchaseRequestOrderRepository links;
    private final RequestProgress progress;
    private final PurchaseService purchase;
    private final PurchaseOrderRepository orders;
    private final PoLineRepository poLines;
    private final MfgOrderRepository mfgOrders;
    private final com.cosmetic.scm.sourcing.RfqRequestLinkRepository rfqLinks;
    private final com.cosmetic.scm.sourcing.RfqRepository rfqs;
    private final MasterLookup lookup;
    private final DocNoService docNo;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;

    public record LineReq(@NotNull(message = "请选择物料") Long itemId,
                          @NotNull(message = "请填写申请数量") @Positive(message = "申请数量要大于 0") @Qty BigDecimal qty,
                          @Size(max = 200, message = "每行说明最多 200 个字") String note) {
    }

    public record SaveReq(@NotNull(message = "请选择需要日期") LocalDate neededBy,
                          @NotBlank(message = "请写明用途") @Size(max = 300, message = "用途最多 300 个字") String reason,
                          Long moId, @NotEmpty(message = "至少一行物料") @Valid List<LineReq> lines) {
    }

    public record DecideReq(boolean approve, @Size(max = 300, message = "说明最多 300 个字") String note) {
    }

    public record ReasonReq(@NotBlank(message = "请填写原因") @Size(max = 300, message = "原因最多 300 个字") String reason) {
    }

    /** 一行采购：满足哪几行申请、向谁买、买多少。可以比申请的多（起订量）或少（分批买）。 */
    public record OrderLineReq(@NotEmpty(message = "请选择要下单的申请") List<@NotNull Long> requestLineIds,
                               @NotNull(message = "请为每种物料选择供应商") Long supplierId,
                               @NotNull(message = "请填写采购数量") @Positive(message = "采购数量要大于 0") @Qty BigDecimal qty) {
    }

    public record OrderReq(@NotEmpty(message = "请选择要下单的申请") @Valid List<OrderLineReq> lines, LocalDate expectedDate) {
    }

    public record LinkReq(@NotNull(message = "请选择申请的物料") Long requestLineId, @NotNull(message = "请选择采购单") Long poLineId,
                          @NotNull(message = "请填写数量") @Positive(message = "数量要大于 0") @Qty BigDecimal qty) {
    }

    /** 可以关联的采购行。left：还没被别的申请占用的数量。 */
    public record LinkOption(Long poLineId, String poNo, Long itemId, String supplierName, LocalDate orderDate, String statusLabel, BigDecimal left) {
    }

    /** dueOn：供应商回复的交期，没回复的是采购期望；late：还没到齐，而且比需要日期晚。 */
    public record OrderView(Long poId, String poNo, String supplierName, String statusLabel, BigDecimal ordered, BigDecimal received, LocalDate dueOn, boolean late) {
    }

    /** also：同样要这种料、还没下完单的其他申请。 */
    public record LineView(Long id, int lineNo, Long itemId, String itemCode, String itemName, String itemType, String unit, BigDecimal qty, String note,
                           BigDecimal ordered, BigDecimal received, BigDecimal remaining, List<OrderView> orders, List<String> also) {
    }

    /** stage：批准以后按下单和到货进度细分，页面按它筛选。moStopped：关联的生产单已经取消或结束，不一定还要买。 */
    public record RequestView(Long id, String requestNo, LocalDate neededBy, String reason, RequestStatus status, String stage, String statusLabel,
                              Long moId, String moNo, String moText, boolean moStopped, String requestedBy, LocalDateTime requestedAt,
                              String decidedBy, LocalDateTime decidedAt, String decisionNote, String closedBy, LocalDateTime closedAt, String closeReason,
                              LocalDateTime doneAt, List<LineView> lines, List<String> rfqNos) {
    }

    @Transactional(readOnly = true)
    public List<RequestView> list() {
        // 很久以前提的、还没办完的也要列出来，不能被最近 300 条挤掉
        Map<Long, PurchaseRequest> out = new LinkedHashMap<>();
        requests.findTop300ByOrderByIdDesc().forEach(r -> out.put(r.getId(), r));
        requests.findByStatusInOrderById(List.of(RequestStatus.PENDING, RequestStatus.APPROVED, RequestStatus.RETURNED)).stream()
                .sorted(Comparator.comparing(PurchaseRequest::getId).reversed()).forEach(r -> out.putIfAbsent(r.getId(), r));
        return views(List.copyOf(out.values()));
    }

    @Transactional(readOnly = true)
    public List<RequestView> listAll() {
        return views(requests.findAllByOrderByIdDesc());
    }

    /** 待批准、已退回，和批准了还没下完单的。总览用。 */
    @Transactional(readOnly = true)
    public List<RequestView> unfinished() {
        return views(requests.findByStatusInOrderById(List.of(RequestStatus.PENDING, RequestStatus.APPROVED, RequestStatus.RETURNED))).stream()
                .filter(r -> r.status() != RequestStatus.APPROVED || r.lines().stream().anyMatch(l -> l.remaining().signum() > 0)).toList();
    }

    @Transactional
    public RequestView create(SaveReq req) {
        List<Item> items = check(req);
        PurchaseRequest r = new PurchaseRequest();
        r.setRequestNo(docNo.next("QG", time.today()));
        r.setRequestedBy(currentUser.usernameOrSystem());
        fill(r, req);
        audit.log("提交采购申请", r.getRequestNo(), describe(req, items), r.getReason());
        return view(r);
    }

    /** 申请人改自己的申请：待批准的直接改，退回的改好重新提交。 */
    @LocksFirst
    @Transactional
    public RequestView update(Long id, SaveReq req) {
        PurchaseRequest r = locked(id);
        requireOwn(r, "修改");
        if (r.getStatus() != RequestStatus.PENDING && r.getStatus() != RequestStatus.RETURNED) {
            throw new BizException(r.getRequestNo() + " " + r.getStatus().getLabel() + "，不能再改。要加料请另提一张申请");
        }
        List<Item> items = check(req);
        List<PurchaseRequestLine> old = own(id);
        Map<Long, Item> im = lookup.itemMap();
        String before = old.stream().map(l -> text(im.get(l.getItemId()), l.getQty())).collect(Collectors.joining("、"));
        lines.deleteAll(old);
        // 行号唯一，先删再插
        lines.flush();
        boolean again = r.getStatus() == RequestStatus.RETURNED;
        String was = "，" + r.getNeededBy() + " 前要";
        fill(r, req);
        audit.log(again ? "重新提交采购申请" : "修改采购申请", r.getRequestNo(), "原为 " + before + was + "；改为 " + describe(req, items), r.getReason());
        return view(r);
    }

    /** 批准或退回，不能处理自己提的。不用签批密码：批准只表示同意去买，花钱由采购单审批管。 */
    @LocksFirst
    @Transactional
    public RequestView decide(Long id, DecideReq req) {
        PurchaseRequest r = locked(id);
        if (r.getStatus() != RequestStatus.PENDING) {
            throw new BizException(r.getRequestNo() + " " + r.getStatus().getLabel() + "，请刷新后再看");
        }
        String note = req.note() == null || req.note().isBlank() ? null : req.note().trim();
        if (!req.approve() && note == null) {
            throw new BizException("退回时请写明原因");
        }
        requireOther(r);
        decided(r, req.approve() ? RequestStatus.APPROVED : RequestStatus.RETURNED, note);
        audit.log(req.approve() ? "批准采购申请" : "退回采购申请", r.getRequestNo(), r.getRequestedBy() + " 申请", note);
        return view(r);
    }

    /** 申请人撤回。已经下了单的不能撤回，要由采购取消采购单。 */
    @LocksFirst
    @Transactional
    public RequestView withdraw(Long id, ReasonReq req) {
        PurchaseRequest r = locked(id);
        requireOwn(r, "撤回");
        if (r.getStatus() != RequestStatus.PENDING && r.getStatus() != RequestStatus.RETURNED && r.getStatus() != RequestStatus.APPROVED) {
            throw new BizException(r.getRequestNo() + " " + r.getStatus().getLabel() + "，不能撤回");
        }
        String placed = orderNos(id);
        if (!placed.isEmpty()) {
            throw new BizException(r.getRequestNo() + " 已经下单（" + placed + "），不要了请联系采购取消采购单");
        }
        closed(r, RequestStatus.CANCELLED, req.reason());
        audit.log("撤回采购申请", r.getRequestNo(), r.getRequestedBy() + " 申请", r.getCloseReason());
        return view(r);
    }

    /** 采购关闭：没下单的部分不买了。已经下的单照常收货。 */
    @LocksFirst
    @Transactional
    public RequestView close(Long id, ReasonReq req) {
        PurchaseRequest r = locked(id);
        if (r.getStatus() != RequestStatus.APPROVED) {
            throw new BizException(r.getRequestNo() + " " + r.getStatus().getLabel() + "，不能关闭"
                    + (r.getStatus() == RequestStatus.PENDING ? "。不同意买的请退回" : ""));
        }
        Map<Long, Item> im = lookup.itemMap();
        List<PurchaseRequestLine> own = own(id);
        Map<Long, BigDecimal> left = progress.remaining(own);
        String rest = own.stream().filter(l -> left.get(l.getId()).signum() > 0).map(l -> text(im.get(l.getItemId()), left.get(l.getId()))).collect(Collectors.joining("、"));
        if (rest.isEmpty()) {
            throw new BizException(r.getRequestNo() + " 已经全部下单，到齐后自动结束。不要了请取消采购单");
        }
        closed(r, RequestStatus.CLOSED, req.reason());
        audit.log("关闭采购申请", r.getRequestNo(), "不再采购 " + rest, r.getCloseReason());
        return view(r);
    }

    /** 转成采购单：同一供应商的合成一张，全部成功才保存。没批准的申请由下单的人一并批准，自己提的不行。 */
    @LocksFirst
    @Transactional
    public List<PoView> order(OrderReq req) {
        List<Long> ids = req.lines().stream().flatMap(l -> l.requestLineIds().stream()).toList();
        Map<Long, PurchaseRequest> rs = requests.lockByLineIds(ids).stream().collect(Collectors.toMap(PurchaseRequest::getId, Function.identity()));
        if (new HashSet<>(ids).size() < ids.size()) {
            throw new BizException("同一行申请选了两次，请刷新后重新选择");
        }
        Map<Long, PurchaseRequestLine> lm = lines.findAllById(ids).stream().collect(Collectors.toMap(PurchaseRequestLine::getId, Function.identity()));
        if (lm.size() < ids.size()) {
            throw BizException.notFound("采购申请的物料");
        }
        rs.values().forEach(this::requireOrderable);
        Map<Long, BigDecimal> left = progress.remaining(lm.values());
        Comparator<PurchaseRequestLine> urgent = Comparator.comparing((PurchaseRequestLine l) -> rs.get(l.getRequestId()).getNeededBy()).thenComparing(PurchaseRequestLine::getId);
        Map<Long, Map<Long, OrderLineReq>> bySupplier = new LinkedHashMap<>();
        for (OrderLineReq l : req.lines()) {
            Set<Long> itemIds = l.requestLineIds().stream().map(id -> lm.get(id).getItemId()).collect(Collectors.toSet());
            Item item = lookup.item(itemIds.iterator().next());
            if (itemIds.size() > 1) {
                throw new BizException("一行采购只能合并同一种物料的申请");
            }
            for (Long id : l.requestLineIds()) {
                if (left.get(id).signum() == 0) {
                    throw new BizException(rs.get(lm.get(id).getRequestId()).getRequestNo() + " 的" + item.getName() + "已经下过单，请刷新后再看");
                }
            }
            if (bySupplier.computeIfAbsent(l.supplierId(), k -> new LinkedHashMap<>()).put(item.getId(), l) != null) {
                throw new BizException(item.getName() + " 向同一供应商下了两行，请合并为一行");
            }
        }
        rs.values().forEach(this::approveByOrdering);
        List<PoView> out = new ArrayList<>();
        for (var e : bySupplier.entrySet()) {
            PoView po = purchase.create(new CreatePoReq(e.getKey(), e.getValue().entrySet().stream().map(x -> new PoLineReq(x.getKey(), x.getValue().qty())).toList(), req.expectedDate()));
            Set<String> nos = new java.util.TreeSet<>();
            for (PoLineView pl : po.lines()) {
                OrderLineReq l = e.getValue().get(pl.itemId());
                List<PurchaseRequestLine> own = l.requestLineIds().stream().map(lm::get).sorted(urgent).toList();
                List<BigDecimal> parts = RequestFill.split(own.stream().map(x -> left.get(x.getId())).toList(), l.qty());
                for (int i = 0; i < own.size(); i++) {
                    if (parts.get(i).signum() > 0) {
                        link(own.get(i).getId(), po.id(), pl.id(), parts.get(i));
                        nos.add(rs.get(own.get(i).getRequestId()).getRequestNo());
                    }
                }
            }
            audit.log("采购申请转采购单", po.poNo(), "满足 " + String.join("、", nos));
            out.add(purchase.get(po.id()));
        }
        return out;
    }

    /** 可以关联的采购行：同一种料、没取消、还有没被申请占用的数量。询价定标生成的、已经直接下了的单从这里对上。 */
    @Transactional(readOnly = true)
    public List<LinkOption> linkOptions(Long id) {
        PurchaseRequest r = requests.findById(id).orElseThrow(() -> BizException.notFound("采购申请"));
        List<PurchaseRequestLine> own = own(id);
        Map<Long, BigDecimal> remaining = progress.remaining(own);
        List<Long> itemIds = own.stream().filter(l -> remaining.get(l.getId()).signum() > 0).map(PurchaseRequestLine::getItemId).toList();
        // 申请以前就到了的货不是为它买的
        List<PoLine> found = itemIds.isEmpty() ? List.of() : poLines.findLinkable(itemIds, r.getRequestedAt().toLocalDate().minusDays(30));
        Map<Long, PurchaseOrder> pos = orders.findAllById(found.stream().map(PoLine::getPoId).distinct().toList()).stream()
                .collect(Collectors.toMap(PurchaseOrder::getId, Function.identity()));
        Map<Long, BigDecimal> used = used(found.stream().map(PoLine::getId).toList());
        Map<Long, Partner> pm = lookup.partnerMap();
        return found.stream().map(l -> {
            PurchaseOrder po = pos.get(l.getPoId());
            return new LinkOption(l.getId(), po.getPoNo(), l.getItemId(), pm.get(po.getSupplierId()).getName(), po.getOrderDate(), statusLabel(po),
                    RequestProgress.supply(po, l).ordered().subtract(used.getOrDefault(l.getId(), BigDecimal.ZERO)));
        }).filter(o -> o.left().signum() > 0).toList();
    }

    /** 关联已有的采购单。先锁采购单再锁申请，和收货的顺序一致。 */
    @LocksFirst
    @Transactional
    public RequestView linkOrder(Long id, LinkReq req) {
        PurchaseOrder po = orders.lockByLineId(req.poLineId()).orElseThrow(() -> BizException.notFound("采购单"));
        PurchaseRequest r = locked(id);
        requireOrderable(r);
        PurchaseRequestLine line = lines.findById(req.requestLineId()).filter(l -> l.getRequestId().equals(id)).orElseThrow(() -> BizException.notFound("采购申请的物料"));
        PoLine pl = poLines.findById(req.poLineId()).orElseThrow();
        Item item = lookup.item(line.getItemId());
        if (!pl.getItemId().equals(line.getItemId())) {
            throw new BizException(po.getPoNo() + " 的这一行不是" + item.getName());
        }
        BigDecimal left = progress.remaining(List.of(line)).get(line.getId());
        if (req.qty().compareTo(left) > 0) {
            throw new BizException(item.getName() + " 还没下单的只有 " + plain(left) + " " + item.getUnit());
        }
        BigDecimal free = RequestProgress.supply(po, pl).ordered().subtract(used(List.of(pl.getId())).getOrDefault(pl.getId(), BigDecimal.ZERO)).max(BigDecimal.ZERO);
        if (req.qty().compareTo(free) > 0) {
            throw new BizException(po.getPoNo() + " 的" + item.getName() + "能关联的只有 " + plain(free) + " " + item.getUnit() + "，其余已取消或给了别的申请");
        }
        approveByOrdering(r);
        link(line.getId(), po.getId(), pl.getId(), req.qty());
        audit.log("采购申请关联采购单", r.getRequestNo(), text(item, req.qty()) + " 由 " + po.getPoNo() + " 满足");
        progress.settle(po.getId());
        return view(r);
    }

    // ---------- 校验和小工具 ----------

    private List<Item> check(SaveReq req) {
        if (req.neededBy().isBefore(time.today())) {
            throw new BizException("需要日期不能早于今天");
        }
        if (req.moId() != null) {
            MfgOrder mo = mfgOrders.findById(req.moId()).orElseThrow(() -> BizException.notFound("生产单"));
            if (stopped(mo)) {
                throw new BizException("生产单 " + mo.getMoNo() + " " + mo.getStatus().getLabel() + "，不用再备料");
            }
        }
        Set<Long> seen = new HashSet<>();
        List<Item> out = new ArrayList<>();
        for (LineReq l : req.lines()) {
            Item item = lookup.item(l.itemId());
            purchase.requireMaterial(item);
            if (!seen.add(item.getId())) {
                throw new BizException(item.getName() + " 在同一申请中重复，请合并为一行");
            }
            out.add(item);
        }
        return out;
    }

    private void fill(PurchaseRequest r, SaveReq req) {
        r.setNeededBy(req.neededBy());
        r.setReason(req.reason().trim());
        r.setMoId(req.moId());
        r.setStatus(RequestStatus.PENDING);
        r.setRequestedAt(time.now());
        requests.save(r);
        int no = 1;
        for (LineReq l : req.lines()) {
            PurchaseRequestLine line = new PurchaseRequestLine();
            line.setRequestId(r.getId());
            line.setLineNo(no++);
            line.setItemId(l.itemId());
            line.setQty(l.qty());
            line.setNote(l.note() == null || l.note().isBlank() ? null : l.note().trim());
            lines.save(line);
        }
    }

    private PurchaseRequest locked(Long id) {
        return requests.lockById(id).orElseThrow(() -> BizException.notFound("采购申请"));
    }

    private void requireOwn(PurchaseRequest r, String action) {
        if (!r.getRequestedBy().equals(currentUser.usernameOrSystem())) {
            throw new BizException("只有申请人 " + r.getRequestedBy() + " 能" + action + "这张申请");
        }
    }

    private void requireOther(PurchaseRequest r) {
        if (r.getRequestedBy().equals(currentUser.usernameOrSystem())) {
            throw new BizException(r.getRequestNo() + " 是您自己提的，要由另一位采购或管理员批准");
        }
    }

    private void requireOrderable(PurchaseRequest r) {
        if (r.getStatus() == RequestStatus.PENDING) {
            requireOther(r);
        } else if (r.getStatus() != RequestStatus.APPROVED) {
            throw new BizException(r.getRequestNo() + " " + r.getStatus().getLabel() + "，不能下单，请刷新后再看");
        }
    }

    private void approveByOrdering(PurchaseRequest r) {
        if (r.getStatus() == RequestStatus.PENDING) {
            decided(r, RequestStatus.APPROVED, null);
            audit.log("批准采购申请", r.getRequestNo(), r.getRequestedBy() + " 申请，下单时一并批准");
        }
    }

    private void decided(PurchaseRequest r, RequestStatus to, String note) {
        r.setStatus(to);
        r.setDecidedBy(currentUser.usernameOrSystem());
        r.setDecidedAt(time.now());
        r.setDecisionNote(note);
        requests.save(r);
    }

    private void closed(PurchaseRequest r, RequestStatus to, String reason) {
        r.setStatus(to);
        r.setClosedBy(currentUser.usernameOrSystem());
        r.setClosedAt(time.now());
        r.setCloseReason(reason.trim());
        requests.save(r);
    }

    private void link(Long requestLineId, Long poId, Long poLineId, BigDecimal qty) {
        PurchaseRequestOrder o = new PurchaseRequestOrder();
        o.setRequestLineId(requestLineId);
        o.setPoId(poId);
        o.setPoLineId(poLineId);
        o.setQty(qty);
        o.setCreatedBy(currentUser.usernameOrSystem());
        o.setCreatedAt(time.now());
        links.save(o);
    }

    private List<PurchaseRequestLine> own(Long id) {
        return lines.findByRequestIdInOrderByRequestIdAscLineNoAsc(List.of(id));
    }

    private Map<Long, BigDecimal> used(Collection<Long> poLineIds) {
        return poLineIds.isEmpty() ? Map.of() : links.findByPoLineIdInOrderById(poLineIds).stream()
                .collect(Collectors.toMap(PurchaseRequestOrder::getPoLineId, PurchaseRequestOrder::getQty, BigDecimal::add));
    }

    /** 还算数的采购单号。 */
    private String orderNos(Long id) {
        return progress.shares(own(id).stream().map(PurchaseRequestLine::getId).toList()).values().stream().flatMap(List::stream)
                .filter(s -> s.ordered().signum() > 0).map(s -> s.po().getPoNo()).distinct().sorted().collect(Collectors.joining("、"));
    }

    private static boolean stopped(MfgOrder mo) {
        return mo.getStatus() != MoStatus.PLANNED && mo.getStatus() != MoStatus.ISSUED;
    }

    private static String statusLabel(PurchaseOrder po) {
        return po.getApprovalStatus() == PoApproval.PENDING ? "待审批" : po.getStatus().getLabel();
    }

    private String describe(SaveReq req, List<Item> items) {
        List<String> out = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            out.add(text(items.get(i), req.lines().get(i).qty()));
        }
        return String.join("、", out) + "，" + req.neededBy() + " 前要";
    }

    private static String text(Item item, BigDecimal qty) {
        return item.getName() + " " + plain(qty) + " " + item.getUnit();
    }

    private static String plain(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }

    private RequestView view(PurchaseRequest r) {
        return views(List.of(r)).get(0);
    }

    private List<RequestView> views(List<PurchaseRequest> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<PurchaseRequestLine> all = lines.findByRequestIdInOrderByRequestIdAscLineNoAsc(list.stream().map(PurchaseRequest::getId).toList());
        Map<Long, List<PurchaseRequestLine>> byRequest = all.stream().collect(Collectors.groupingBy(PurchaseRequestLine::getRequestId));
        List<Long> allLineIds = all.stream().map(PurchaseRequestLine::getId).toList();
        Map<Long, List<Share>> shares = progress.shares(allLineIds);
        Map<Long, List<String>> rfqNosByRequest = new HashMap<>();
        if (!allLineIds.isEmpty()) {
            List<com.cosmetic.scm.sourcing.RfqRequestLink> rLinks = rfqLinks.findByRequestLineIdIn(allLineIds);
            if (!rLinks.isEmpty()) {
                Map<Long, Long> lineToReq = all.stream().collect(Collectors.toMap(PurchaseRequestLine::getId, PurchaseRequestLine::getRequestId));
                Map<Long, com.cosmetic.scm.sourcing.Rfq> rfqMap = rfqs.findAllById(rLinks.stream().map(com.cosmetic.scm.sourcing.RfqRequestLink::getRfqId).distinct().toList())
                        .stream().collect(Collectors.toMap(com.cosmetic.scm.sourcing.Rfq::getId, Function.identity()));
                for (var rl : rLinks) {
                    var rfq = rfqMap.get(rl.getRfqId());
                    if (rfq != null && rfq.getStatus() != com.cosmetic.scm.domain.RfqStatus.CANCELLED) {
                        rfqNosByRequest.computeIfAbsent(lineToReq.get(rl.getRequestLineId()), k -> new ArrayList<>()).add(rfq.getRfqNo());
                    }
                }
            }
        }
        Map<Long, MfgOrder> mos = mfgOrders.findAllById(list.stream().map(PurchaseRequest::getMoId).filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(MfgOrder::getId, Function.identity()));
        Map<Long, Item> im = lookup.itemMap();
        Map<Long, Partner> pm = lookup.partnerMap();
        // 每种料还有哪些申请没下完单，提醒批准和下单的人别重复买
        Map<Long, List<String>> waiting = new HashMap<>();
        if (list.stream().anyMatch(r -> RequestProgress.OPEN.contains(r.getStatus()))) {
            Map<Long, PurchaseRequest> open = requests.findByStatusInOrderById(RequestProgress.OPEN).stream().collect(Collectors.toMap(PurchaseRequest::getId, Function.identity()));
            List<PurchaseRequestLine> openLines = open.isEmpty() ? List.of() : lines.findByRequestIdInOrderByRequestIdAscLineNoAsc(open.keySet());
            Map<Long, BigDecimal> left = progress.remaining(openLines);
            openLines.stream().filter(l -> left.get(l.getId()).signum() > 0)
                    .forEach(l -> waiting.computeIfAbsent(l.getItemId(), k -> new ArrayList<>()).add(open.get(l.getRequestId()).getRequestNo()));
        }
        return list.stream().map(r -> {
            List<LineView> lv = byRequest.getOrDefault(r.getId(), List.of()).stream().map(l -> {
                Item i = im.get(l.getItemId());
                List<Share> own = shares.getOrDefault(l.getId(), List.of());
                BigDecimal ordered = RequestProgress.ordered(own);
                BigDecimal remaining = l.getQty().subtract(ordered).max(BigDecimal.ZERO);
                boolean open = RequestProgress.OPEN.contains(r.getStatus());
                return new LineView(l.getId(), l.getLineNo(), i.getId(), i.getCode(), i.getName(), i.getItemType().name(), i.getUnit(), l.getQty(), l.getNote(),
                        ordered, RequestProgress.received(own), remaining, own.stream().map(s -> orderView(r, s, pm)).toList(),
                        !open || remaining.signum() == 0 ? List.of() : waiting.getOrDefault(i.getId(), List.of()).stream().filter(no -> !no.equals(r.getRequestNo())).distinct().toList());
            }).toList();
            MfgOrder mo = r.getMoId() == null ? null : mos.get(r.getMoId());
            String stage = stage(r, lv);
            return new RequestView(r.getId(), r.getRequestNo(), r.getNeededBy(), r.getReason(), r.getStatus(), stage, STAGE_LABELS.getOrDefault(stage, r.getStatus().getLabel()),
                    r.getMoId(), mo == null ? null : mo.getMoNo(), mo == null ? null : im.get(mo.getFgItemId()).getName() + "，" + mo.getStatus().getLabel(), mo != null && stopped(mo),
                    r.getRequestedBy(), r.getRequestedAt(), r.getDecidedBy(), r.getDecidedAt(), r.getDecisionNote(), r.getClosedBy(), r.getClosedAt(), r.getCloseReason(), r.getDoneAt(), lv,
                    rfqNosByRequest.getOrDefault(r.getId(), List.of()).stream().distinct().sorted().toList());
        }).toList();
    }

    private static final Map<String, String> STAGE_LABELS = Map.of("TO_ORDER", "待下单", "PART_ORDERED", "部分已下单", "ORDERED", "已下单待到货");

    private static String stage(PurchaseRequest r, List<LineView> lv) {
        if (r.getStatus() != RequestStatus.APPROVED) {
            return r.getStatus().name();
        }
        boolean left = lv.stream().anyMatch(l -> l.remaining().signum() > 0);
        return !left ? "ORDERED" : lv.stream().anyMatch(l -> l.ordered().signum() > 0) ? "PART_ORDERED" : "TO_ORDER";
    }

    private static OrderView orderView(PurchaseRequest r, Share s, Map<Long, Partner> pm) {
        PurchaseOrder po = s.po();
        LocalDate due = po.getPromisedDate() != null ? po.getPromisedDate() : po.getExpectedDate();
        boolean waiting = (po.getStatus() == PoStatus.OPEN || po.getStatus() == PoStatus.PARTIAL) && s.received().compareTo(s.ordered()) < 0;
        return new OrderView(po.getId(), po.getPoNo(), pm.get(po.getSupplierId()).getName(), statusLabel(po), s.ordered(), s.received(), due,
                waiting && due != null && due.isAfter(r.getNeededBy()));
    }
}
