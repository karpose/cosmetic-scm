package com.cosmetic.scm.architecture.fixtures;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface FixtureRepository {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from Item x where x.id = :id")
    Object lockById(Long id);

    @Query(value = "SELECT * FROM item WHERE id = :id\n  FOR   UPDATE", nativeQuery = true)
    Object lockNative(Long id);

    Object findPlain(Long id);
}
