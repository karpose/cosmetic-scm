package com.cosmetic.scm.plm;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkdayCalendarRepository extends JpaRepository<WorkdayCalendar, LocalDate> {

    List<WorkdayCalendar> findAllByOrderByCalDateAsc();
}
