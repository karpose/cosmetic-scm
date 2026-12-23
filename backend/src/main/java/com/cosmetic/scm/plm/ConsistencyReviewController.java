package com.cosmetic.scm.plm;

import java.util.List;

import com.cosmetic.scm.plm.ConsistencyReviewService.CreateReq;
import com.cosmetic.scm.plm.ConsistencyReviewService.Fact;
import com.cosmetic.scm.plm.ConsistencyReviewService.Ledger;
import com.cosmetic.scm.plm.ConsistencyReviewService.ReviewReq;
import com.cosmetic.scm.plm.ConsistencyReviewService.ReviewView;
import com.cosmetic.scm.plm.ConsistencyReviewService.WithdrawReq;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 生产一致性审核。审核只给质量安全负责人。 */
@RestController
@RequestMapping("/api/plm/consistency-reviews")
@RequiredArgsConstructor
public class ConsistencyReviewController {

    private static final String SUBMITTERS = "hasAnyRole('MASTER_DATA','PRODUCTION','QA','QSO')";

    private final ConsistencyReviewService service;

    @GetMapping
    public Ledger ledger() {
        return service.ledger();
    }

    @GetMapping("/{id}/facts")
    public List<Fact> facts(@PathVariable Long id) {
        return service.facts(id);
    }

    @PostMapping
    @PreAuthorize(SUBMITTERS)
    public ReviewView create(@Valid @RequestBody CreateReq req) {
        return service.create(req);
    }

    @PostMapping("/{id}/review")
    @PreAuthorize("hasRole('QSO')")
    public ReviewView review(@PathVariable Long id, @Valid @RequestBody ReviewReq req) {
        return service.review(id, req);
    }

    @PostMapping("/{id}/withdraw")
    @PreAuthorize(SUBMITTERS)
    public ReviewView withdraw(@PathVariable Long id, @Valid @RequestBody WithdrawReq req) {
        return service.withdraw(id, req);
    }
}
