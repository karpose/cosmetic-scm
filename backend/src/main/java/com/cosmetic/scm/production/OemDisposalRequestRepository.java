package com.cosmetic.scm.production;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemDisposalRequestRepository extends JpaRepository<OemDisposalRequest, Long> {

    List<OemDisposalRequest> findTop200ByOrderByIdDesc();

    List<OemDisposalRequest> findByFactoryIdOrderByIdDesc(Long factoryId);

    long countByStatus(String status);
}
