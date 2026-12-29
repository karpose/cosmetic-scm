package com.cosmetic.scm.production;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OemFirstArticleRepository extends JpaRepository<OemFirstArticle, Long> {

    List<OemFirstArticle> findTop200ByOrderByIdDesc();

    List<OemFirstArticle> findByFactoryIdOrderByIdDesc(Long factoryId);

    List<OemFirstArticle> findByMoIdOrderByIdDesc(Long moId);

    long countByStatus(String status);
}
