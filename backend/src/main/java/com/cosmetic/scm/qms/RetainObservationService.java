package com.cosmetic.scm.qms;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.cosmetic.scm.audit.AuditService;
import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.common.LocksFirst;
import com.cosmetic.scm.common.TimeProvider;
import com.cosmetic.scm.domain.CaseStatus;
import com.cosmetic.scm.domain.RetainCheck;
import com.cosmetic.scm.domain.RetainObservationResult;
import com.cosmetic.scm.domain.RetainStatus;
import com.cosmetic.scm.domain.rules.RetainObservationRule;
import com.cosmetic.scm.inventory.Batch;
import com.cosmetic.scm.inventory.BatchRepository;
import com.cosmetic.scm.master.MasterLookup;
import com.cosmetic.scm.security.CurrentUser;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * 留样定期观察（《化妆品生产质量管理规范》第十八条、第五十六条；检查要点委托生产版第 16 项第 3、4 点）。
 * 质量部门按留样管理制度定期观察在库留样，记录使用期限内的质量情况。周期 {@code scm.retain.observe-interval-months}（默认 6 个月），
 * 下次观察日的算法在 {@link RetainObservationRule}。使用期限内观察异常的生成重大偏差挂到批次（同一份留样的偏差还没关的并入同一份），
 * 由质量部门分析原因、评估冻结和召回；系统不自动冻结、不自动召回。
 * <p>
 * 所有写操作先按 id 顺序锁留样行（事务第一句），所以作废的接口路径带留样 id；有偏差要并入时再锁偏差（顺序 留样 → 偏差）。
 * 一份留样一天只能有一条有效记录（dup_key 唯一），记录只增不改，录错的写原因作废，作废不自动关偏差。
 * 规则见 docs/PLM-默认规则.md 的“留样观察”。
 */
@Service
public class RetainObservationService {

    /** 一次最多登记多少份留样。 */
    public static final int MAX_ENTRIES = 300;

    private final RetainObservationRepository observations;
    private final RetainSampleRepository samples;
    private final RetainSiteRepository sites;
    private final BatchRepository batches;
    private final DeviationRepository deviationRepo;
    private final DeviationService deviations;
    private final MasterLookup lookup;
    private final AuditService audit;
    private final TimeProvider time;
    private final CurrentUser currentUser;
    private final int intervalMonths;

    public RetainObservationService(RetainObservationRepository observations, RetainSampleRepository samples, RetainSiteRepository sites,
                                    BatchRepository batches, DeviationRepository deviationRepo, DeviationService deviations, MasterLookup lookup,
                                    AuditService audit, TimeProvider time, CurrentUser currentUser,
                                    @Value("${scm.retain.observe-interval-months:6}") int intervalMonths) {
        this.observations = observations;
        this.samples = samples;
        this.sites = sites;
        this.batches = batches;
        this.deviationRepo = deviationRepo;
        this.deviations = deviations;
        this.lookup = lookup;
        this.audit = audit;
        this.time = time;
        this.currentUser = currentUser;
        this.intervalMonths = intervalMonths;
    }

    public record Entry(@NotNull(message = "请选择留样") Long sampleId,
                        @NotNull(message = "请选择观察结果") RetainObservationResult result,
                        @Size(max = 300, message = "说明最多 300 个字") String note) {
    }

    public record ObserveReq(@NotNull(message = "请选择观察日期") LocalDate observedOn,
                             @NotEmpty(message = "请勾选观察了哪些方面") Set<RetainCheck> checks,
                             @NotEmpty(message = "请选择要登记的留样") @Size(max = MAX_ENTRIES, message = "一次最多登记 300 份留样") List<@Valid Entry> entries) {
    }

    public record VoidReq(@NotBlank(message = "请写明作废原因") @Size(max = 300, message = "作废原因最多 300 个字") String reason) {
    }

    public record Option(String code, String label) {
    }

    public record ObservationView(Long id, Long sampleId, Long batchId, String batchNo, String itemName, LocalDate observedOn,
                                  RetainObservationResult result, String resultLabel, List<RetainCheck> checks, String checksLabel, String note,
                                  LocalDate expDate, boolean withinShelfLife, Long deviationId, String deviationNo, boolean deviationOpen, String deviationStatusLabel,
                                  boolean voided, String voidReason, String voidedBy, LocalDateTime voidedAt, String createdBy, LocalDateTime createdAt) {
    }

    /** 一份留样的观察状态：lastObservedOn 最近一次有效观察，nextDue 下次观察日（不再要求的为空）。 */
    public record ObserveStatus(LocalDate lastObservedOn, LocalDate nextDue, RetainObservationRule.State state, String stateLabel, boolean problem) {
    }

    /** 登记结果：deviationNos 使用期限内异常生成或并入的偏差。 */
    public record ObserveResult(int count, int abnormal, List<String> deviationNos) {
    }

    /** 到期或逾期要观察的留样，总览待办用。 */
    public record DueRow(Long sampleId, String batchNo, String itemName, String siteName, String location, LocalDate retainedOn,
                         LocalDate lastObservedOn, LocalDate nextDue, LocalDate expDate, boolean overdue) {
    }

    /** 自查第 16 项的留样观察部分：problems 要注意的，lines 仅供参考的明细。 */
    public record Check(boolean warn, String summary, List<String> problems, List<String> lines) {
    }

    public int intervalMonths() {
        return intervalMonths;
    }

    @Transactional(readOnly = true)
    public List<Option> checkOptions() {
        return Arrays.stream(RetainCheck.values()).map(c -> new Option(c.name(), c.getLabel())).toList();
    }

    /**
     * 登记一次观察（可以一次登记多份留样）。先按 id 顺序锁住所有留样（事务第一句）再判断状态、查重。
     * 使用期限内异常的生成重大偏差挂到批次；这份留样上次异常的偏差还没关的并入同一份。
     */
    @LocksFirst
    @Transactional
    public ObserveResult observe(ObserveReq req) {
        List<Long> ids = req.entries().stream().map(Entry::sampleId).filter(Objects::nonNull).distinct().sorted().toList();
        Map<Long, RetainSample> locked = new LinkedHashMap<>();
        for (Long id : ids) {
            locked.put(id, samples.lockById(id).orElseThrow(() -> BizException.notFound("留样记录")));
        }
        if (ids.size() != req.entries().size()) {
            throw new BizException("同一份留样只能填一行");
        }
        LocalDate on = req.observedOn();
        if (on.isAfter(time.today())) {
            throw new BizException("观察日期不能晚于今天");
        }
        Map<Long, Batch> bm = batches.findAllById(locked.values().stream().map(RetainSample::getBatchId).toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        List<RetainCheck> picked = req.checks().stream().filter(Objects::nonNull).distinct().sorted().toList();
        if (picked.isEmpty()) {
            throw new BizException("请勾选观察了哪些方面");
        }
        String checks = picked.stream().map(Enum::name).collect(Collectors.joining(","));
        String checksLabel = picked.stream().map(RetainCheck::getLabel).collect(Collectors.joining("、"));
        List<RetainObservation> saved = new ArrayList<>();
        List<String> devNos = new ArrayList<>();
        for (Entry e : req.entries()) {
            RetainSample s = locked.get(e.sampleId());
            Batch b = bm.get(s.getBatchId());
            String batchNo = b == null ? "#" + s.getId() : b.getBatchNo();
            if (s.getStatus() != RetainStatus.HELD) {
                throw new BizException(batchNo + " 的留样" + s.getStatus().getLabel() + "，不用再观察");
            }
            if (on.isBefore(s.getCreatedAt().toLocalDate())) {
                throw new BizException(batchNo + " 是 " + s.getCreatedAt().toLocalDate() + " 留样的，观察日期不能早于留样日");
            }
            String dup = s.getId() + "/" + on;
            if (observations.existsByDupKey(dup)) {
                throw new BizException(batchNo + " 在 " + on + " 已经登记过观察；录错的请先作废那条再重新登记");
            }
            String note = blankToNull(e.note());
            if (e.result() == RetainObservationResult.ABNORMAL && note == null) {
                throw new BizException(batchNo + " 观察异常，请写明异常情况（如分层、变色、异味、漏液、胀包）");
            }
            LocalDate exp = b == null ? null : b.getExpDate();
            RetainObservation o = new RetainObservation();
            o.setSampleId(s.getId());
            o.setBatchId(s.getBatchId());
            o.setObservedOn(on);
            o.setResult(e.result());
            o.setChecks(checks);
            o.setNote(note);
            o.setExpDate(exp);
            o.setWithinShelfLife(RetainObservationRule.withinShelfLife(on, exp));
            o.setDupKey(dup);
            o.setVoided(false);
            o.setCreatedBy(currentUser.usernameOrSystem());
            o.setCreatedAt(time.now());
            String devText = "";
            if (RetainObservationRule.deviationNeeded(e.result(), on, exp)) {
                Deviation d = openDeviationOf(s.getId());
                if (d == null) {
                    String item = b == null ? "" : lookup.item(b.getItemId()).getName();
                    d = deviations.createForRetain(batchNo, s.getBatchId(), on, "留样观察异常：" + batchNo + " " + item,
                            "留样观察发现异常：批号 " + batchNo + "（" + item + "），" + on + " 观察（" + checksLabel + "），限期使用日期 "
                                    + (exp == null ? "未登记" : exp) + "。异常情况：" + note
                                    + "。留样在使用期限内变质的，要及时分析原因，评估是否冻结批次、依法召回已上市销售的这批产品（GMP 第十八条）。");
                    devText = "，使用期限内异常，生成偏差 " + d.getDeviationNo();
                } else {
                    devText = "，使用期限内异常，并入还没关闭的偏差 " + d.getDeviationNo();
                }
                o.setDeviationId(d.getId());
                devNos.add(d.getDeviationNo());
            } else if (e.result() == RetainObservationResult.ABNORMAL) {
                devText = "，已过使用期限，只记录";
            }
            observations.save(o);
            saved.add(o);
            audit.log("登记留样观察", batchNo, on + " " + e.result().getLabel() + "（" + checksLabel + "）" + devText, note);
        }
        int abnormal = (int) saved.stream().filter(o -> o.getResult() == RetainObservationResult.ABNORMAL).count();
        return new ObserveResult(saved.size(), abnormal, devNos.stream().distinct().toList());
    }

    /** 这份留样上次使用期限内异常的偏差还没关的，锁住偏差（顺序 留样 → 偏差）后返回，用来并入；否则返回 null。 */
    private Deviation openDeviationOf(Long sampleId) {
        Long devId = observations.findFirstBySampleIdAndVoidedFalseAndDeviationIdIsNotNullOrderByIdDesc(sampleId)
                .map(RetainObservation::getDeviationId).orElse(null);
        if (devId == null) {
            return null;
        }
        Deviation d = deviationRepo.lockById(devId).orElse(null);
        return d != null && d.getStatus() == CaseStatus.OPEN ? d : null;
    }

    /** 作废一条观察：先锁留样（事务第一句），再锁记录。偏差不自动关闭。 */
    @LocksFirst
    @Transactional
    public ObservationView voidObservation(Long sampleId, Long id, VoidReq req) {
        samples.lockById(sampleId).orElseThrow(() -> BizException.notFound("留样记录"));
        RetainObservation o = observations.lockByIdAndSampleId(id, sampleId).orElseThrow(() -> BizException.notFound("留样观察记录"));
        if (o.isVoided()) {
            throw new BizException("这条观察记录已经作废");
        }
        o.setVoided(true);
        o.setDupKey(null);
        o.setVoidReason(req.reason().trim());
        o.setVoidedBy(currentUser.usernameOrSystem());
        o.setVoidedAt(time.now());
        observations.save(o);
        ObservationView v = views(List.of(o)).get(0);
        audit.log("作废留样观察", v.batchNo(), o.getObservedOn() + " " + o.getResult().getLabel() + "，登记人 " + o.getCreatedBy()
                + (v.deviationNo() == null ? "" : "；偏差 " + v.deviationNo() + " 不自动关闭，请质量部门评估"), o.getVoidReason());
        return v;
    }

    /** 这些留样的观察记录（含作废的），按留样分组，新的在前。 */
    @Transactional(readOnly = true)
    public Map<Long, List<ObservationView>> historyOf(Collection<Long> sampleIds) {
        if (sampleIds.isEmpty()) {
            return Map.of();
        }
        return views(observations.findBySampleIdInOrderByObservedOnDescIdDesc(sampleIds)).stream()
                .collect(Collectors.groupingBy(ObservationView::sampleId, LinkedHashMap::new, Collectors.toList()));
    }

    /** asOf 这天各份在库留样的观察状态（不在库的不返回）。 */
    @Transactional(readOnly = true)
    public Map<Long, ObserveStatus> statusOf(Collection<RetainSample> list, Map<Long, Batch> bm, LocalDate asOf) {
        Map<Long, LocalDate> last = lastObserved(asOf);
        Map<Long, ObserveStatus> out = new HashMap<>();
        for (RetainSample s : list) {
            if (s.getStatus() != RetainStatus.HELD) {
                continue;
            }
            Batch b = bm.get(s.getBatchId());
            LocalDate exp = b == null ? null : b.getExpDate();
            LocalDate l = last.get(s.getId());
            LocalDate due = RetainObservationRule.nextDue(s.getCreatedAt().toLocalDate(), l, exp, intervalMonths);
            RetainObservationRule.State st = RetainObservationRule.state(s.getCreatedAt().toLocalDate(), l, exp, intervalMonths, asOf);
            out.put(s.getId(), new ObserveStatus(l, due, st, st.getLabel(), st.problem()));
        }
        return out;
    }

    /** 今天到期或逾期要观察的在库留样，按下次观察日排序。 */
    @Transactional(readOnly = true)
    public List<DueRow> due() {
        LocalDate today = time.today();
        List<RetainSample> held = samples.findByStatus(RetainStatus.HELD);
        if (held.isEmpty()) {
            return List.of();
        }
        Map<Long, Batch> bm = batchesOf(held);
        Map<Long, ObserveStatus> st = statusOf(held, bm, today);
        Map<Long, RetainSite> sm = sitesById();
        return held.stream().filter(s -> {
                    ObserveStatus x = st.get(s.getId());
                    return x != null && (x.state() == RetainObservationRule.State.OVERDUE || x.state() == RetainObservationRule.State.DUE);
                })
                .map(s -> {
                    Batch b = bm.get(s.getBatchId());
                    ObserveStatus x = st.get(s.getId());
                    RetainSite site = s.getSiteId() == null ? null : sm.get(s.getSiteId());
                    return new DueRow(s.getId(), b == null ? "#" + s.getId() : b.getBatchNo(), b == null ? "" : lookup.item(b.getItemId()).getName(),
                            site == null ? null : site.getName(), s.getLocation(), s.getCreatedAt().toLocalDate(), x.lastObservedOn(), x.nextDue(),
                            b == null ? null : b.getExpDate(), x.state() == RetainObservationRule.State.OVERDUE);
                })
                .sorted(Comparator.comparing(DueRow::nextDue).thenComparing(DueRow::batchNo)).toList();
    }

    /**
     * 自查第 16 项的留样观察部分。期间结束时（今天以前）在库、期间结束前留样的，按截至那天的观察记录算有没有逾期；
     * 期间内使用期限内观察异常的列出偏差和是否关闭。期间结束后用完或销毁的留样不再计入（按现在的台账算）。
     */
    @Transactional(readOnly = true)
    public Check check(LocalDate from, LocalDate to) {
        LocalDate asOf = to.isAfter(time.today()) ? time.today() : to;
        List<RetainSample> held = samples.findByStatus(RetainStatus.HELD).stream()
                .filter(s -> !s.getCreatedAt().toLocalDate().isAfter(asOf)).toList();
        Map<Long, Batch> bm = batchesOf(held);
        Map<Long, ObserveStatus> st = statusOf(held, bm, asOf);
        List<String> problems = new ArrayList<>();
        held.stream().filter(s -> st.containsKey(s.getId()) && st.get(s.getId()).state() == RetainObservationRule.State.OVERDUE)
                .sorted(Comparator.comparing(s -> st.get(s.getId()).nextDue()))
                .forEach(s -> {
                    ObserveStatus x = st.get(s.getId());
                    Batch b = bm.get(s.getBatchId());
                    problems.add((b == null ? "#" + s.getId() : b.getBatchNo()) + "：留样观察应在 " + x.nextDue() + " 前做，"
                            + (x.lastObservedOn() == null ? "留样后还没有观察记录" : "最近一次观察是 " + x.lastObservedOn()));
                });
        long count = observations.countByVoidedFalseAndObservedOnBetween(from, to);
        List<RetainObservation> abnormal = observations.findByVoidedFalseAndResultAndObservedOnBetweenOrderByObservedOnAsc(RetainObservationResult.ABNORMAL, from, to);
        List<String> lines = new ArrayList<>();
        int openDev = 0;
        for (ObservationView v : views(abnormal)) {
            if (!v.withinShelfLife()) {
                lines.add(v.batchNo() + "：" + v.observedOn() + " 观察异常（已过使用期限，只记录）：" + v.note());
            } else if (v.deviationOpen()) {
                openDev++;
                problems.add(v.batchNo() + "：" + v.observedOn() + " 留样观察异常，偏差 " + v.deviationNo() + " 还没关闭，请分析原因、评估是否召回");
            } else {
                lines.add(v.batchNo() + "：" + v.observedOn() + " 留样观察异常，偏差 " + v.deviationNo() + " 已关闭");
            }
        }
        long overdue = problems.size() - openDev;
        String summary = "留样观察（每 " + intervalMonths + " 个月一次，使用期限届满时再看一次）：期间内观察 " + count + " 次"
                + (abnormal.isEmpty() ? "，没有异常" : "，异常 " + abnormal.size() + " 次" + (openDev > 0 ? "，" + openDev + " 次偏差还没关闭" : ""))
                + (overdue > 0 ? "；期间结束时 " + overdue + " 份在库留样观察逾期" : held.isEmpty() ? "" : "；期间结束时在库留样都按期观察了") + "。";
        return new Check(!problems.isEmpty(), summary, problems, lines);
    }

    /** 期间内的观察记录（含作废的），导出用。 */
    @Transactional(readOnly = true)
    public List<ObservationView> exportRows(LocalDate from, LocalDate to) {
        return views(observations.findByObservedOnBetweenOrderByObservedOnAscIdAsc(from, to));
    }

    private Map<Long, LocalDate> lastObserved(LocalDate asOf) {
        Map<Long, LocalDate> m = new HashMap<>();
        for (Object[] r : observations.lastObserved(asOf)) {
            m.put((Long) r[0], (LocalDate) r[1]);
        }
        return m;
    }

    private Map<Long, Batch> batchesOf(Collection<RetainSample> list) {
        return batches.findAllById(list.stream().map(RetainSample::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
    }

    private Map<Long, RetainSite> sitesById() {
        return sites.findAll().stream().collect(Collectors.toMap(RetainSite::getId, Function.identity()));
    }

    private List<ObservationView> views(List<RetainObservation> list) {
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, Batch> bm = batches.findAllById(list.stream().map(RetainObservation::getBatchId).distinct().toList()).stream()
                .collect(Collectors.toMap(Batch::getId, Function.identity()));
        Map<Long, Deviation> dm = deviationRepo.findAllById(list.stream().map(RetainObservation::getDeviationId).filter(Objects::nonNull).distinct().toList())
                .stream().collect(Collectors.toMap(Deviation::getId, Function.identity()));
        return list.stream().map(o -> {
            Batch b = bm.get(o.getBatchId());
            Deviation d = o.getDeviationId() == null ? null : dm.get(o.getDeviationId());
            List<RetainCheck> checks = o.getChecks() == null || o.getChecks().isBlank() ? List.of()
                    : Arrays.stream(o.getChecks().split(",")).map(RetainCheck::valueOf).toList();
            return new ObservationView(o.getId(), o.getSampleId(), o.getBatchId(), b == null ? null : b.getBatchNo(),
                    b == null ? null : lookup.item(b.getItemId()).getName(), o.getObservedOn(), o.getResult(), o.getResult().getLabel(), checks,
                    checks.stream().map(RetainCheck::getLabel).collect(Collectors.joining("、")), o.getNote(), o.getExpDate(), o.isWithinShelfLife(),
                    o.getDeviationId(), d == null ? null : d.getDeviationNo(), d != null && d.getStatus() == CaseStatus.OPEN,
                    d == null ? null : d.getStatus().getLabel(), o.isVoided(), o.getVoidReason(),
                    o.getVoidedBy(), o.getVoidedAt(), o.getCreatedBy(), o.getCreatedAt());
        }).toList();
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }
}
