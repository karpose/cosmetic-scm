package com.cosmetic.scm.quality;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 上市放行时质量安全负责人看过的出厂检验报告文件（V91）。附件只增不删，这里存文件名和 SHA-256 快照，只新增不修改。 */
@Entity
@Table(name = "release_file")
@Getter
@Setter
@NoArgsConstructor
public class ReleaseFile {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long decisionId;

    private Long attachmentId;

    private String fileName;

    private String sha256;
}
