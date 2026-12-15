package com.savemyseat.hold;


import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

public interface HoldRepository extends JpaRepository<Hold, Long> {

    @Query("SELECT h.id FROM Hold h WHERE h.status = :status AND h.expiresAt < :now")
    List<Long> findIdsByStatusAndExpiresAtBefore(
            @Param("status") HoldStatus status,
            @Param("now") OffsetDateTime now
    );

    @Modifying
    @Query("UPDATE Hold h SET h.status = 'EXPIRED' WHERE h.id = :id AND h.status = 'ACTIVE' AND h.expiresAt < :now")
    int markExpiredIfActive(@Param("id") Long id, @Param("now") OffsetDateTime now);

    /**
     * Locks the row until the transaction ends, so a status check made on the
     * result cannot go stale. Lock order is order, then hold, then ticket tier.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("SELECT h FROM Hold h WHERE h.id = :id")
    Optional<Hold> findByIdWithLock(@Param("id") Long id);

}
