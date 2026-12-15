package com.savemyseat.event;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface EventRepository extends JpaRepository<Event, Long> {

    /**
     * Events the viewer may see: everything except drafts, plus the viewer's own
     * drafts. {@code venueId} and {@code status} are optional filters;
     * {@code viewerId} is null for anonymous callers, who never see drafts.
     */
    @Query("""
            SELECT e FROM Event e
            WHERE (:venueId IS NULL OR e.venue.id = :venueId)
              AND (:status IS NULL OR e.status = :status)
              AND (e.status <> com.savemyseat.event.EventStatus.DRAFT
                   OR e.venue.organizer.id = :viewerId)
            """)
    Page<Event> findVisible(@Param("venueId") Long venueId,
                            @Param("status") EventStatus status,
                            @Param("viewerId") Long viewerId,
                            Pageable pageable);

}
