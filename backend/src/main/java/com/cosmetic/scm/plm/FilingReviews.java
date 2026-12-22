package com.cosmetic.scm.plm;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import com.cosmetic.scm.common.BizException;
import com.cosmetic.scm.domain.FilingReviewItem;
import com.cosmetic.scm.domain.FilingReviewResult;
import com.cosmetic.scm.domain.FilingReviewSubject;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import lombok.RequiredArgsConstructor;

import org.springframework.stereotype.Component;

/** 备案资料和年度报告共用的逐项审核记录。调用方先锁住被审核的单据。 */
@Component
@RequiredArgsConstructor
public class FilingReviews {

    private final FilingReviewRepository reviews;
    private final FilingReviewLineRepository lines;

    public record ItemReq(@NotNull FilingReviewItem item, @NotNull(message = "请逐项选择审核结果") FilingReviewResult result, @Size(max = 300) String note) {
    }

    public record ReviewReq(@NotNull(message = "请逐项审核") List<@Valid @NotNull ItemReq> items, @Size(max = 500) String conclusion,
                     @NotBlank(message = "请输入签批密码") String password) {
    }

    public record ItemView(FilingReviewItem item, String itemLabel, FilingReviewResult result, String resultLabel, String note) {
    }

    public record ReviewView(Integer roundNo, boolean passed, String conclusion, String reviewedBy, LocalDateTime reviewedAt,
                      String fixNote, String fixedBy, LocalDateTime fixedAt, List<ItemView> items) {
    }

    /** 各项都符合的审核（示例数据和测试用）。 */
    public static ReviewReq allPass(FilingReviewSubject subject, String conclusion, String password) {
        return new ReviewReq(FilingReviewItem.of(subject).stream().map(i -> new ItemReq(i, FilingReviewResult.PASS, null)).toList(), conclusion, password);
    }

    /** 记一轮审核。有一项要整改就不通过。 */
    FilingReview record(FilingReviewSubject subject, Long subjectId, ReviewReq req, String reviewer, LocalDateTime now) {
        Map<FilingReviewItem, ItemReq> byItem = new EnumMap<>(FilingReviewItem.class);
        for (ItemReq i : req.items()) {
            if (i.item().getSubject() != subject || byItem.put(i.item(), i) != null) {
                throw new BizException("审核项目不对或重复：" + i.item().getLabel());
            }
        }
        List<FilingReviewItem> expected = FilingReviewItem.of(subject);
        List<String> missing = expected.stream().filter(i -> !byItem.containsKey(i)).map(FilingReviewItem::getLabel).toList();
        if (!missing.isEmpty()) {
            throw new BizException("还有项目没审核：" + String.join("、", missing));
        }
        for (ItemReq i : byItem.values()) {
            if (i.result() != FilingReviewResult.PASS && blank(i.note()) == null) {
                throw new BizException(i.item().getLabel() + "选了“" + i.result().getLabel() + "”，请写明" + (i.result() == FilingReviewResult.FIX ? "要整改什么" : "为什么不适用"));
            }
            if (i.result() == FilingReviewResult.NA && subject == FilingReviewSubject.ANNUAL) {
                throw new BizException("年度报告的" + i.item().getLabel() + "必须审核，不能选不适用");
            }
        }
        int round = reviews.findFirstBySubjectAndSubjectIdOrderByRoundNoDesc(subject, subjectId).map(r -> r.getRoundNo() + 1).orElse(1);
        FilingReview r = new FilingReview();
        r.setSubject(subject);
        r.setSubjectId(subjectId);
        r.setRoundNo(round);
        r.setPassed(byItem.values().stream().noneMatch(i -> i.result() == FilingReviewResult.FIX));
        r.setConclusion(blank(req.conclusion()));
        r.setReviewedBy(reviewer);
        r.setReviewedAt(now);
        reviews.save(r);
        List<FilingReviewLine> out = new ArrayList<>();
        for (FilingReviewItem item : expected) {
            FilingReviewLine l = new FilingReviewLine();
            l.setReviewId(r.getId());
            l.setItem(item);
            l.setResult(byItem.get(item).result());
            l.setNote(blank(byItem.get(item).note()));
            out.add(l);
        }
        lines.saveAll(out);
        return r;
    }

    /** 重新送审：整改情况补在最近没通过的那一轮上。 */
    void fixed(FilingReviewSubject subject, Long subjectId, String note, String by, LocalDateTime now) {
        FilingReview r = reviews.findFirstBySubjectAndSubjectIdOrderByRoundNoDesc(subject, subjectId).orElseThrow(() -> BizException.notFound("审核记录"));
        r.setFixNote(note.trim());
        r.setFixedBy(by);
        r.setFixedAt(now);
        reviews.save(r);
    }

    List<ReviewView> of(FilingReviewSubject subject, Long subjectId) {
        List<FilingReview> list = reviews.findBySubjectAndSubjectIdOrderByRoundNo(subject, subjectId);
        if (list.isEmpty()) {
            return List.of();
        }
        Map<Long, List<ItemView>> byReview = lines.findByReviewIdInOrderById(list.stream().map(FilingReview::getId).toList()).stream()
                .collect(Collectors.groupingBy(FilingReviewLine::getReviewId, Collectors.mapping(
                        l -> new ItemView(l.getItem(), l.getItem().getLabel(), l.getResult(), l.getResult().getLabel(), l.getNote()), Collectors.toList())));
        return list.stream().map(r -> new ReviewView(r.getRoundNo(), r.isPassed(), r.getConclusion(), r.getReviewedBy(), r.getReviewedAt(),
                r.getFixNote(), r.getFixedBy(), r.getFixedAt(), byReview.getOrDefault(r.getId(), List.of()))).toList();
    }

    /** 审计里写要整改的项目。 */
    static String problems(ReviewReq req) {
        return req.items().stream().filter(i -> i.result() == FilingReviewResult.FIX).map(i -> i.item().getLabel() + "：" + i.note().trim())
                .collect(Collectors.joining("；"));
    }

    static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }
}
