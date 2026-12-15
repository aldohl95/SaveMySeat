package com.savemyseat.event;


import com.savemyseat.auth.CurrentUserProvider;
import com.savemyseat.event.dto.CreateEventRequest;
import com.savemyseat.event.dto.EventResponse;
import com.savemyseat.event.dto.UpdateEventRequest;
import com.savemyseat.exception.ResourceErrors;
import com.savemyseat.venue.Venue;
import com.savemyseat.venue.VenueRepository;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

@Service
@Transactional(readOnly = true)
@RequiredArgsConstructor
public class EventService {
    private final VenueRepository venueRepository;
    private final EventRepository eventRepository;
    private final CurrentUserProvider currentUserProvider;
    private final MeterRegistry registry;

    @Transactional
    @PreAuthorize("hasRole('ORGANIZER')")
    public EventResponse createEvent(CreateEventRequest dto){
        Timer.Sample sample = Timer.start(registry);
        try {
            Venue venue =
                    venueRepository.findById(dto.venueId()).orElseThrow(() -> ResourceErrors.notFound("Venue", dto.venueId()));

            Long currentUserId = currentUserProvider.getCurrentUser().getId();
            if (!Objects.equals(venue.getOrganizer().getId(), currentUserId)) {
                throw ResourceErrors.notOwned("Venue", dto.venueId(), currentUserId);
            }

            Event event = new Event(
                    venue,
                    dto.name(),
                    dto.description(),
                    dto.startsAt(),
                    dto.endsAt(),
                    EventStatus.DRAFT
            );
            registry.counter("events.created").increment();
            return toResponse(eventRepository.save(event));
        }finally{
            sample.stop(registry.timer("event.creation.time"));
        }
    }

    public Page<EventResponse> listEvents(Long venueId,
                                          EventStatus status,
                                          Pageable pageable){
        return eventRepository.findVisible(venueId, status, currentUserId(), pageable)
                .map(this::toResponse);
    }

    public EventResponse getEventById(Long eventId){
        return eventRepository.findById(eventId)
                .filter(event -> event.isVisibleTo(currentUserId()))
                .map(this::toResponse)
                .orElseThrow(() -> ResourceErrors.notFound("Event", eventId));
    }

    private Long currentUserId(){
        return currentUserProvider.findCurrentUserId().orElse(null);
    }

    @Transactional
    @PreAuthorize("hasRole('ORGANIZER')")
    public void deleteEventById(Long eventId){
        Event event = requireOwnedEvent(eventId);
        eventRepository.delete(event);
    }

    @Transactional
    @PreAuthorize("hasRole('ORGANIZER')")
    public EventResponse updateEvent(Long eventId, UpdateEventRequest dto){
        Event event = requireOwnedEvent(eventId);

        if(dto.name() != null) event.setName(dto.name());
        if(dto.description() != null) event.setDescription(dto.description());
        if(dto.startsAt() != null) event.setStartsAt(dto.startsAt());
        if(dto.endsAt() != null) event.setEndsAt(dto.endsAt());
        if(dto.status() != null) {
            event.setStatus(dto.status());
            if(event.getStatus() == EventStatus.PUBLISHED){
                registry.counter("event.published").increment();
            }
        }

        return toResponse(eventRepository.save(event));
    }

    private Event requireOwnedEvent(Long eventId){
        Event event =
                eventRepository.findById(eventId).orElseThrow(() -> ResourceErrors.notFound("Event", eventId));

        Long ownerId = event.getVenue().getOrganizer().getId();
        Long currentUserId = currentUserProvider.getCurrentUser().getId();

        if(!Objects.equals(ownerId, currentUserId)){
            throw ResourceErrors.notOwned("Event", eventId, currentUserId);
        }

        return event;
    }

    private EventResponse toResponse(Event event){
        return new EventResponse(
                event.getId(),
                event.getVenue().getId(),
                event.getName(),
                event.getDescription(),
                event.getStartsAt(),
                event.getEndsAt(),
                event.getStatus(),
                event.getCreatedAt(),
                event.getUpdatedAt()
        );
    }


}
