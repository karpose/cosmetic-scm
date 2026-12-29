package com.cosmetic.scm.oemsupply;

import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 受托生产企业门户对已批准标签设计稿版本的签收确认记录。 */
@Entity
@Table(name = "oem_artwork_ack")
@Getter
@Setter
@NoArgsConstructor
public class OemArtworkAck {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long artworkId;

    private Long factoryId;

    private String ackedBy;

    private LocalDateTime ackedAt;

    private String note;
}
