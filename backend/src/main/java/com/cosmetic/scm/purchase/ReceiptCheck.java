package com.cosmetic.scm.purchase;

import java.time.LocalDateTime;
import java.util.EnumMap;
import java.util.Map;

import com.cosmetic.scm.domain.CheckResult;
import com.cosmetic.scm.domain.ReceiptCheckItem;
import com.cosmetic.scm.domain.rules.ReceiptCheckRule;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 一批采购物料的进货查验记录。内容不改，录错的重新登记，旧的留原因。 */
@Entity
@Table(name = "receipt_check")
@Getter
@Setter
@NoArgsConstructor
public class ReceiptCheck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long batchId;

    /** 有效记录是批次 id，被更正的为空。 */
    private Long dupKey;

    /** 送货单号或送货票证编号。 */
    private String deliveryNo;

    @Enumerated(EnumType.STRING)
    private CheckResult docsResult;

    @Enumerated(EnumType.STRING)
    private CheckResult labelResult;

    @Enumerated(EnumType.STRING)
    private CheckResult certResult;

    @Enumerated(EnumType.STRING)
    private CheckResult packageResult;

    @Enumerated(EnumType.STRING)
    private CheckResult importResult;

    private String issueNote;

    private String checkedBy;

    private LocalDateTime checkedAt;

    private String voidedBy;

    private LocalDateTime voidedAt;

    private String voidReason;

    public Map<ReceiptCheckItem, CheckResult> results() {
        Map<ReceiptCheckItem, CheckResult> m = new EnumMap<>(ReceiptCheckItem.class);
        m.put(ReceiptCheckItem.DOCS, docsResult);
        m.put(ReceiptCheckItem.LABEL, labelResult);
        m.put(ReceiptCheckItem.CERT, certResult);
        m.put(ReceiptCheckItem.PACKAGE, packageResult);
        m.put(ReceiptCheckItem.IMPORT, importResult);
        return m;
    }

    /** 没有的项目（包材的进口检验检疫）记不适用。 */
    void setResults(Map<ReceiptCheckItem, CheckResult> m) {
        docsResult = m.get(ReceiptCheckItem.DOCS);
        labelResult = m.get(ReceiptCheckItem.LABEL);
        certResult = m.get(ReceiptCheckItem.CERT);
        packageResult = m.get(ReceiptCheckItem.PACKAGE);
        importResult = m.getOrDefault(ReceiptCheckItem.IMPORT, CheckResult.NA);
    }

    public ReceiptCheckRule.Status status() {
        return ReceiptCheckRule.status(results().values());
    }
}
