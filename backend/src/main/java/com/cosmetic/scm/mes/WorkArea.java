package com.cosmetic.scm.mes;

import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 生产区域。同一区域同一时间只能有一张单在做，清场时从这里选。 */
@Entity
@Table(name = "work_area")
@Getter
@Setter
@NoArgsConstructor
public class WorkArea {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;

    private String note;

    private boolean active;

    private String createdBy;

    private LocalDateTime createdAt;
}
