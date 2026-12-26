package com.cosmetic.scm.production;

import jakarta.persistence.LockModeType;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

public interface OwnProductionRepository extends JpaRepository<OwnProductionSetting, Long> {

    @Query("select s from OwnProductionSetting s where s.id = 1")
    OwnProductionSetting current();

    /** 开关用：等正在下的自产工单写完再查还有没有没完工的。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from OwnProductionSetting s where s.id = 1")
    OwnProductionSetting lockCurrent();

    /** 下自产工单用：几张单之间不互相等，和关闭开关互斥。只在写事务里用。 */
    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select s from OwnProductionSetting s where s.id = 1")
    OwnProductionSetting lockShared();
}
