package com.savemyseat;

import com.savemyseat.event.Event;
import com.savemyseat.event.EventRepository;
import com.savemyseat.event.EventStatus;
import com.savemyseat.hold.Hold;
import com.savemyseat.hold.HoldRepository;
import com.savemyseat.order.Order;
import com.savemyseat.order.OrderRepository;
import com.savemyseat.order.OrderStatus;
import com.savemyseat.tickettier.TicketTier;
import com.savemyseat.tickettier.TicketTierRepository;
import com.savemyseat.user.Role;
import com.savemyseat.user.User;
import com.savemyseat.user.UserRepository;
import com.savemyseat.venue.Venue;
import com.savemyseat.venue.VenueRepository;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.not;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
@ExtendWith(OutputCaptureExtension.class)
class ApiHardeningIntegrationTest {

    private static final long MISSING_ID = 999_999_999L;

    @Autowired MockMvc mockMvc;
    @Autowired UserRepository userRepository;
    @Autowired VenueRepository venueRepository;
    @Autowired EventRepository eventRepository;
    @Autowired TicketTierRepository ticketTierRepository;
    @Autowired HoldRepository holdRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired MeterRegistry registry;

    private User organizer;
    private User stranger;
    private Venue venue;
    private Event published;
    private Event draft;
    private TicketTier draftTier;
    private Hold hold;
    private Order order;

    @BeforeEach
    void setUp() {
        organizer = saveUser();
        stranger = saveUser();
        venue = venueRepository.save(new Venue(organizer, "Hall", "desc", "1 Main St",
                "Springfield", "IL", "62701"));
        published = saveEvent(EventStatus.PUBLISHED);
        draft = saveEvent(EventStatus.DRAFT);
        draftTier = ticketTierRepository.save(new TicketTier(draft, "GA", 1000L, 10));

        TicketTier tier = new TicketTier(published, "GA", 1000L, 10);
        tier.setReserved(1);
        tier = ticketTierRepository.save(tier);
        hold = holdRepository.save(new Hold(organizer, tier, 1,
                OffsetDateTime.now(ZoneOffset.UTC).plusMinutes(10)));
        order = orderRepository.save(new Order(organizer, hold, tier, 1, 1000L));
    }

    @Test
    void draftEventsAndTheirTiersAreHiddenFromEveryoneButTheirOrganizer() throws Exception {
        String list = "/api/events?venueId=" + venue.getId();
        String drafts = list + "&status=DRAFT";
        String event = "/api/events/" + draft.getId();
        String tiers = "/api/tickettiers?eventId=" + draft.getId();
        String tier = "/api/tickettiers/" + draftTier.getId();

        for (RequestPostProcessor caller : List.<RequestPostProcessor>of(r -> r, as(stranger))) {
            mockMvc.perform(get(list).with(caller))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content[*].id", hasItem(published.getId().intValue())))
                    .andExpect(jsonPath("$.content[*].id", not(hasItem(draft.getId().intValue()))));
            mockMvc.perform(get(drafts).with(caller))
                    .andExpect(jsonPath("$.content").isEmpty());
            mockMvc.perform(get(event).with(caller)).andExpect(status().isNotFound());
            mockMvc.perform(get(tiers).with(caller))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.content").isEmpty());
            mockMvc.perform(get(tier).with(caller)).andExpect(status().isNotFound());
        }

        mockMvc.perform(get(list).with(as(organizer)))
                .andExpect(jsonPath("$.content[*].id", hasItem(draft.getId().intValue())));
        mockMvc.perform(get(event).with(as(organizer))).andExpect(status().isOk());
        mockMvc.perform(get(tiers).with(as(organizer)))
                .andExpect(jsonPath("$.content.length()").value(1));
        mockMvc.perform(get(tier).with(as(organizer))).andExpect(status().isOk());
    }

    @Test
    void malformedJsonGets400ProblemDetail() throws Exception {
        mockMvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\": "))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Request body is missing or malformed"));
    }

    @Test
    void nonNumericIdGets400ProblemDetail() throws Exception {
        mockMvc.perform(get("/api/events/abc"))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.detail").value("Invalid value for parameter 'id'"));
    }

    @Test
    void exceptionMessagesAreNotReturnedToClients() throws Exception {
        // 404, 409 (capacity), 409 (state), 400 (illegal argument), 409 (email), 401
        expectDetail(get("/api/events/" + MISSING_ID), 404, "Resource not found");
        expectDetail(json(HttpMethod.POST, "/api/holds",
                        "{\"tierId\":%d,\"quantity\":10}".formatted(hold.getTicketTier().getId()))
                        .with(as(stranger)),
                409, "Not enough tickets available");
        expectDetail(json(HttpMethod.POST, "/api/orders/" + order.getId() + "/refund", "")
                        .with(as(organizer)),
                409, "The request conflicts with the current state of the resource");

        draftTier.setSold(5);
        ticketTierRepository.save(draftTier);
        expectDetail(json(HttpMethod.PATCH, "/api/tickettiers/" + draftTier.getId(),
                        "{\"capacity\":1}").with(as(organizer)),
                400, "The request is invalid");

        expectDetail(json(HttpMethod.POST, "/api/auth/register", """
                        {"firstName":"A","lastName":"B","email":"%s","password":"long-enough-pass"}
                        """.formatted(organizer.getEmail())),
                409, "An account with this email already exists");
        expectDetail(json(HttpMethod.POST, "/api/auth/login",
                        "{\"email\":\"%s\",\"password\":\"wrong\"}".formatted(organizer.getEmail())),
                401, "Invalid credentials");
    }

    /** {id} is a resource owned by {@code organizer}; the caller is {@code stranger}. */
    @ParameterizedTest
    @CsvSource(delimiter = '|', quoteCharacter = '`', value = {
            "PATCH  | /api/venues/{id}        | {}                         | Venue",
            "DELETE | /api/venues/{id}        | {}                         | Venue",
            "POST   | /api/events             | {\"venueId\":{id},\"name\":\"n\",\"startsAt\":\"2030-01-01T00:00:00Z\",\"endsAt\":\"2030-01-01T01:00:00Z\"} | Venue",
            "PATCH  | /api/events/{id}        | {}                         | Event",
            "DELETE | /api/events/{id}        | {}                         | Event",
            "POST   | /api/tickettiers        | {\"eventId\":{id},\"tierName\":\"n\",\"priceCents\":1,\"capacity\":1} | Event",
            "PATCH  | /api/tickettiers/{id}   | {}                         | Ticket tier",
            "DELETE | /api/tickettiers/{id}   | {}                         | Ticket tier",
            "GET    | /api/holds/{id}         | {}                         | Hold",
            "DELETE | /api/holds/{id}         | {}                         | Hold",
            "POST   | /api/orders             | {\"holdId\":{id}}          | Hold",
            "GET    | /api/orders/{id}        | {}                         | Order",
            "POST   | /api/orders/{id}/pay    | {\"stripeSessionId\":\"s\"} | Order",
            "DELETE | /api/orders/{id}        | {}                         | Order",
            "POST   | /api/orders/{id}/refund | {}                         | Order"
    })
    void foreignResourceLooksMissingAndDenialIsLoggedOnce(
            String method, String path, String body, String resource, CapturedOutput output)
            throws Exception {
        long foreignId = switch (resource) {
            case "Venue" -> venue.getId();
            case "Event" -> published.getId();
            case "Ticket tier" -> draftTier.getId();
            case "Hold" -> hold.getId();
            case "Order" -> order.getId();
            default -> throw new IllegalArgumentException(resource);
        };

        String missing = notFoundMessage(method, path, body, MISSING_ID);
        assertThat(output.getOut()).doesNotContain("Ownership check denied");

        String foreign = notFoundMessage(method, path, body, foreignId);
        assertThat(foreign).isEqualTo(missing).isEqualTo(resource + " not found: {id}");
        assertThat(output.getOut()).containsOnlyOnce("Ownership check denied");
        assertThat(output.getOut().lines().filter(l -> l.contains("Ownership check denied")))
                .singleElement().asString()
                .contains("\"level\":\"WARN\"")
                .contains("resource=%s, resourceId=%d, userId=%d"
                        .formatted(resource, foreignId, stranger.getId()));
    }

    @Test
    void creatingAnEventAndCompletingAnOrderIncrementTheirCounters() throws Exception {
        double events = registry.counter("events.created").count();
        double orders = registry.counter("orders.completed").count();

        mockMvc.perform(json(HttpMethod.POST, "/api/events", """
                        {"venueId":%d,"name":"n","startsAt":"2030-01-01T00:00:00Z","endsAt":"2030-01-01T01:00:00Z"}
                        """.formatted(venue.getId())).with(as(organizer)))
                .andExpect(status().isCreated());
        mockMvc.perform(json(HttpMethod.POST, "/api/orders/" + order.getId() + "/pay",
                        "{\"stripeSessionId\":\"cs_test\"}").with(as(organizer)))
                .andExpect(status().isOk());

        assertThat(registry.counter("events.created").count()).isEqualTo(events + 1);
        assertThat(registry.counter("orders.completed").count()).isEqualTo(orders + 1);
    }

    /**
     * Two simultaneous requests that both consume the same hold: exactly one may
     * win, and the hold's single ticket must leave {@code reserved} exactly once.
     */
    @ParameterizedTest
    @CsvSource({"pay,pay", "pay,cancel", "cancel,cancel", "release,release", "pay,release"})
    void racingRequestsConsumeAHoldOnlyOnce(String first, String second) throws Exception {
        for (int attempt = 0; attempt < 10; attempt++) {
            setUp();
            // Other customers' holds, so a double decrement is not masked by the
            // reserved >= 0 constraint.
            TicketTier tier = ticketTierRepository.findById(hold.getTicketTier().getId()).orElseThrow();
            tier.setReserved(5);
            ticketTierRepository.save(tier);

            CountDownLatch gate = new CountDownLatch(1);
            List<Integer> statuses;
            try (ExecutorService executor = Executors.newFixedThreadPool(2)) {
                Future<Integer> a = executor.submit(() -> consumeHold(first, gate));
                Future<Integer> b = executor.submit(() -> consumeHold(second, gate));
                gate.countDown();
                statuses = List.of(a.get(30, TimeUnit.SECONDS), b.get(30, TimeUnit.SECONDS));
            }

            assertThat(statuses).containsExactlyInAnyOrder(200, 409);
            TicketTier after = ticketTierRepository.findById(tier.getId()).orElseThrow();
            boolean paid = orderRepository.findById(order.getId()).orElseThrow()
                    .getStatus() == OrderStatus.PAID;
            assertThat(after.getReserved()).isEqualTo(4);
            assertThat(after.getSold()).isEqualTo(paid ? 1 : 0);
        }
    }

    private int consumeHold(String action, CountDownLatch gate) throws Exception {
        MockHttpServletRequestBuilder request = switch (action) {
            case "pay" -> json(HttpMethod.POST, "/api/orders/" + order.getId() + "/pay",
                    "{\"stripeSessionId\":\"cs_test\"}");
            case "cancel" -> json(HttpMethod.DELETE, "/api/orders/" + order.getId(), "");
            case "release" -> json(HttpMethod.DELETE, "/api/holds/" + hold.getId(), "");
            default -> throw new IllegalArgumentException(action);
        };
        gate.await();
        return mockMvc.perform(request.with(as(organizer))).andReturn().getResponse().getStatus();
    }

    private String notFoundMessage(String method, String path, String body, long id)
            throws Exception {
        String idText = Long.toString(id);
        MvcResult result = mockMvc.perform(json(HttpMethod.valueOf(method),
                        path.replace("{id}", idText), body.replace("{id}", idText))
                        .with(as(stranger)))
                .andExpect(status().isNotFound())
                .andReturn();
        return result.getResolvedException().getMessage().replace(idText, "{id}");
    }

    private void expectDetail(
            MockHttpServletRequestBuilder request,
            int status, String detail) throws Exception {
        mockMvc.perform(request)
                .andExpect(status().is(status))
                .andExpect(jsonPath("$.detail").value(detail));
    }

    private static MockHttpServletRequestBuilder json(
            HttpMethod method, String path, String body) {
        return request(method, path).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static RequestPostProcessor as(User user) {
        return authentication(new UsernamePasswordAuthenticationToken(user.getId().toString(), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + user.getRole()))));
    }

    private User saveUser() {
        return userRepository.save(new User("Test", "User", UUID.randomUUID() + "@test.local",
                "$2a$10$abcdefghijklmnopqrstuv", Role.ORGANIZER));
    }

    private Event saveEvent(EventStatus status) {
        OffsetDateTime start = OffsetDateTime.now(ZoneOffset.UTC).plusDays(1);
        return eventRepository.save(new Event(venue, status + " event", "desc", start,
                start.plusHours(2), status));
    }
}
