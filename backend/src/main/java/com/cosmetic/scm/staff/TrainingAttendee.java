package com.cosmetic.scm.staff;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** 参加一次培训的人和考核结果，姓名和岗位是登记时的快照。 */
@Entity
@Table(name = "training_attendee")
@Getter
@Setter
@NoArgsConstructor
public class TrainingAttendee {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long sessionId;

    private Long staffId;

    private String staffName;

    private String postName;

    /** 空：没有考核。 */
    private Boolean passed;

    private String score;
}
