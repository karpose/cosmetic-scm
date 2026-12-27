package com.cosmetic.scm.plm;

import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface NpdWorkRepository extends JpaRepository<NpdWork, Long> {
    List<NpdWork> findByProjectIdOrderByIdDesc(Long projectId);
}
