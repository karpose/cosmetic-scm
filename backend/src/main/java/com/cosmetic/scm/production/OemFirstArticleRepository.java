package com.cosmetic.scm.production;

import java.util.List;
import java.util.Optional;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OemFirstArticleRepository extends JpaRepository<OemFirstArticle, Long> {

    List<OemFirstArticle> findTop200ByOrderByIdDesc();

    List<OemFirstArticle> findAllByOrderByIdDesc();

    List<OemFirstArticle> findByFactoryIdOrderByIdDesc(Long factoryId);

    List<OemFirstArticle> findByMoIdOrderByIdDesc(Long moId);

    List<OemFirstArticle> findByStatusOrderByIdAsc(String status);

    List<OemFirstArticle> findByFactoryIdAndStatusOrderByIdDesc(Long factoryId, String status);

    boolean existsByMoIdAndStatus(Long moId, String status);

    long countByStatus(String status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select f from OemFirstArticle f where f.id = :id")
    Optional<OemFirstArticle> lockById(@Param("id") Long id);
}
