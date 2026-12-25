package com.cosmetic.scm.production;

import java.time.LocalDateTime;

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

import com.cosmetic.scm.domain.FactoryReply;
import com.cosmetic.scm.domain.rules.OemOrderRule;

/** 受托厂对委托单某一版的回复：接单或提出异议。只增不改，异议的答复补在同一行。 */
@Entity
@Table(name = "mo_factory_reply")
@Getter
@Setter
@NoArgsConstructor
public class MoFactoryReply {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long moId;

    private int revisionNo;

    @Enumerated(EnumType.STRING)
    private FactoryReply reply;

    private String note;

    /** 受托厂不用门户，由品牌方登记的。 */
    private boolean offline;

    /** 线下登记时受托厂的确认人。 */
    private String factoryPerson;

    private String createdBy;

    private LocalDateTime createdAt;

    private String handledNote;

    private String handledBy;

    private LocalDateTime handledAt;

    public static MoFactoryReply of(MfgOrder mo, FactoryReply reply, String note, String by, LocalDateTime at) {
        MoFactoryReply r = new MoFactoryReply();
        r.setMoId(mo.getId());
        r.setRevisionNo(mo.getRevisionNo());
        r.setReply(reply);
        r.setNote(note);
        r.setCreatedBy(by);
        r.setCreatedAt(at);
        return r;
    }

    /** last 为空是从来没有回复过。 */
    public static OemOrderRule.ReplyState state(MfgOrder mo, MoFactoryReply last) {
        return last == null ? OemOrderRule.ReplyState.WAITING
                : OemOrderRule.reply(mo.getRevisionNo(), last.getReply(), last.getRevisionNo(), last.getHandledAt() != null);
    }
}
