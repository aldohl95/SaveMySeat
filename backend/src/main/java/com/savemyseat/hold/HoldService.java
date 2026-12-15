package com.savemyseat.hold;

import com.savemyseat.auth.CurrentUserProvider;
import com.savemyseat.exception.ResourceErrors;
import com.savemyseat.hold.dto.CreateHoldRequest;
import com.savemyseat.hold.dto.HoldResponse;
import com.savemyseat.tickettier.TicketTier;
import com.savemyseat.tickettier.TicketTierRepository;
import com.savemyseat.user.User;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

@Service
@RequiredArgsConstructor
@Slf4j
@Transactional(readOnly = true)
public class HoldService {

    private final HoldRepository holdRepository;
    private final TicketTierRepository ticketTierRepository;
    private final CurrentUserProvider currentUserProvider;
    private final MeterRegistry registry;

    @Transactional
    public HoldResponse createHold(CreateHoldRequest dto){
        Timer.Sample sample = Timer.start(registry);
        try {
            User user = currentUserProvider.getCurrentUser();

            TicketTier tier =
                    ticketTierRepository.findByIdWithLock(dto.tierId()).orElseThrow(() -> ResourceErrors.notFound("Ticket tier", dto.tierId()));
            int available =
                    tier.getCapacity() - tier.getSold() - tier.getReserved();
            if (dto.quantity() > available) {
                registry.counter("holds.failed.insufficient_capacity").increment();
                throw new InsufficientCapacityException("Insufficient Tickets " +
                        "available: request " + dto.quantity() + ", available " + available);
            }

            tier.setReserved(tier.getReserved() + dto.quantity());

            Hold hold = new Hold(user, tier, dto.quantity(),
                    OffsetDateTime.now(ZoneOffset.UTC).plus(10, ChronoUnit.MINUTES));
            Hold saved = holdRepository.saveAndFlush(hold);
            registry.counter("holds.created").increment();
            return toResponse(saved);
        }finally{
            sample.stop(registry.timer("hold.creation.time"));
        }
    }
    @Transactional
    public HoldResponse releaseHold(Long holdId){
        Timer.Sample sample = Timer.start(registry);
        try {
            Hold hold =
                    holdRepository.findByIdWithLock(holdId).orElseThrow(() -> ResourceErrors.notFound("Hold", holdId));
            User user = currentUserProvider.getCurrentUser();
            if (!Objects.equals(user.getId(), hold.getUser().getId())) {
                throw ResourceErrors.notOwned("Hold", holdId, user.getId());
            }

            if (hold.getStatus() != HoldStatus.ACTIVE) {
                throw new IllegalStateException("Hold cannot be released from " +
                        "status: " + hold.getStatus());
            }

            TicketTier tier =
                    ticketTierRepository.findByIdWithLock(hold.getTicketTier().getId()).orElseThrow(() -> ResourceErrors.notFound("Ticket tier", hold.getTicketTier().getId()));
            tier.setReserved(tier.getReserved() - hold.getQuantity());
            hold.setStatus(HoldStatus.RELEASED);

            Hold saved = holdRepository.saveAndFlush(hold);
            registry.counter("holds.expired").increment();
            return toResponse(saved);
        }finally{
            sample.stop(registry.timer("hold.expiration.processing.time"));
        }
    }

    public HoldResponse getHoldById(Long holdId){
        Hold hold =
                holdRepository.findById(holdId).orElseThrow(() -> ResourceErrors.notFound("Hold", holdId));

        User currentUser = currentUserProvider.getCurrentUser();

        if(!Objects.equals(currentUser.getId(), hold.getUser().getId())){
            throw ResourceErrors.notOwned("Hold", holdId, currentUser.getId());
        }

        return toResponse(hold);

    }
    //Internal only will be called by orderservice after payment succeeds no
    // Http exposure
    @Transactional
    public HoldResponse convertHold (Long holdId){
        Hold hold =
                holdRepository.findByIdWithLock(holdId).orElseThrow(() -> ResourceErrors.notFound("Hold", holdId));
        if(hold.getStatus() != HoldStatus.ACTIVE){
            throw new IllegalStateException("Hold cannot not be converted " +
                    "from status: " + hold.getStatus());
        }

        if(OffsetDateTime.now(ZoneOffset.UTC).isAfter(hold.getExpiresAt())){
            throw new IllegalStateException("Hold has expired");
        }

        TicketTier tier =
                ticketTierRepository.findByIdWithLock(hold.getTicketTier().getId()).orElseThrow(() -> ResourceErrors.notFound("Ticket tier", hold.getTicketTier().getId()));
        tier.setReserved(tier.getReserved() - hold.getQuantity());
        tier.setSold(tier.getSold() + hold.getQuantity());
        hold.setStatus(HoldStatus.CONVERTED);
        Hold saved = holdRepository.saveAndFlush(hold);

        return toResponse(saved);

    }


    private HoldResponse toResponse(Hold hold){
        return new HoldResponse(
                hold.getId(),
                hold.getTicketTier().getId(),
                hold.getQuantity(),
                hold.getStatus(),
                hold.getExpiresAt(),
                hold.getCreatedAt(),
                hold.getUpdatedAt()
        );
    }

}
