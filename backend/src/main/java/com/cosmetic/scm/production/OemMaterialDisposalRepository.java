package com.cosmetic.scm.production;

import java.time.LocalDate;
import java.util.List;

import com.cosmetic.scm.domain.MaterialDisposalKind;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemMaterialDisposalRepository extends JpaRepository<OemMaterialDisposal, Long> {

    List<OemMaterialDisposal> findTop200ByOrderByIdDesc();

    List<OemMaterialDisposal> findByKindOrderById(MaterialDisposalKind kind);

    List<OemMaterialDisposal> findByHandledOnBetweenOrderById(LocalDate from, LocalDate to);
}
