package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.time.LocalDateTime;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 年度法定节假日与调休上班日历，用于特殊化妆品延续申请期与留样地点 20 个工作日精准推算。 */
@Entity
@Table(name = "workday_calendar")
@Getter
@Setter
@NoArgsConstructor
public class WorkdayCalendar {

    public static final String KIND_HOLIDAY = "HOLIDAY";
    public static final String KIND_WORKDAY = "WORKDAY";

    @Id
    private LocalDate calDate;

    /** HOLIDAY 法定节假日 / WORKDAY 调休上班日 */
    private String kind;

    private String name;

    private String createdBy;

    private LocalDateTime createdAt;
}
