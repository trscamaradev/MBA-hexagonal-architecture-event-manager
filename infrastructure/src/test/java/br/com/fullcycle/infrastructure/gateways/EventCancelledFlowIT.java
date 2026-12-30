package br.com.fullcycle.infrastructure.gateways;

import br.com.fullcycle.IntegrationTest;
import br.com.fullcycle.application.event.CancelEventUseCase;
import br.com.fullcycle.application.event.SubscribeCustomerToEventUseCase;
import br.com.fullcycle.domain.customer.Customer;
import br.com.fullcycle.domain.customer.CustomerId;
import br.com.fullcycle.domain.customer.CustomerRepository;
import br.com.fullcycle.domain.event.Event;
import br.com.fullcycle.domain.event.EventCancelled;
import br.com.fullcycle.domain.event.EventId;
import br.com.fullcycle.domain.event.EventRepository;
import br.com.fullcycle.domain.event.ticket.Ticket;
import br.com.fullcycle.domain.event.ticket.TicketRepository;
import br.com.fullcycle.domain.event.ticket.TicketStatus;
import br.com.fullcycle.domain.partner.Partner;
import br.com.fullcycle.domain.partner.PartnerRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Duration;
import java.time.Instant;
import java.util.function.BooleanSupplier;

/**
 * Prova o fluxo assíncrono de ponta a ponta: EventCancelled -> fila -> CancelEventTicketsUseCase.
 */
class EventCancelledFlowIT extends IntegrationTest {

    private static final Duration TIMEOUT = Duration.ofSeconds(15);

    @Autowired
    private QueueGateway queueGateway;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private SubscribeCustomerToEventUseCase subscribeCustomerToEventUseCase;

    @Autowired
    private CancelEventUseCase cancelEventUseCase;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private PartnerRepository partnerRepository;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private TicketRepository ticketRepository;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        // O H2 grava a String em uma coluna JSON como um literal JSON e a devolve com aspas e escapes, o que impede
        // o relay de ler o conteúdo. O MySQL devolve o JSON original, então a coluna é ajustada somente no teste.
        jdbcTemplate.execute("delete from outbox");
        jdbcTemplate.execute("alter table outbox alter column content varchar(4000)");

        ticketRepository.deleteAll();
        eventRepository.deleteAll();
        customerRepository.deleteAll();
        partnerRepository.deleteAll();
    }

    @Test
    @DisplayName("Deve cancelar os tickets do evento ao publicar o EventCancelled na fila")
    public void testPublishEventCancelledOnQueue() throws Exception {
        // given
        final var anEventId = EventId.unique();
        ticketRepository.create(Ticket.newTicket(CustomerId.unique(), anEventId));
        ticketRepository.create(Ticket.newTicket(CustomerId.unique(), anEventId));
        final var otherEventTicket = ticketRepository.create(Ticket.newTicket(CustomerId.unique(), EventId.unique()));

        final var content = mapper.writeValueAsString(new EventCancelled(anEventId));

        // when
        queueGateway.publish(content);

        // then
        waitUntil(() -> allTicketsCancelled(anEventId, 2));
        Assertions.assertEquals(
                TicketStatus.PENDING,
                ticketRepository.ticketOfId(otherEventTicket.ticketId()).get().status()
        );
    }

    @Test
    @DisplayName("Deve cancelar os tickets do evento passando pela outbox, relay e fila")
    public void testCancelEventThroughOutboxAndRelay() {
        // given
        final var aPartner = partnerRepository.create(Partner.newPartner("John Doe", "41.536.538/0001-00", "john.doe@gmail.com"));
        final var aCustomer = customerRepository.create(Customer.newCustomer("John Doe", "123.456.789-01", "john.doe@gmail.com"));
        final var anEvent = eventRepository.create(Event.newEvent("Disney on Ice", "2021-01-01", 10, aPartner));
        final var anEventId = anEvent.eventId();

        subscribeCustomerToEventUseCase.execute(
                new SubscribeCustomerToEventUseCase.Input(aCustomer.customerId().value(), anEventId.value())
        );
        waitUntil(() -> ticketRepository.ticketsByEventId(anEventId).size() == 1);
        Assertions.assertEquals(TicketStatus.PENDING, ticketRepository.ticketsByEventId(anEventId).get(0).status());

        // when
        cancelEventUseCase.execute(new CancelEventUseCase.Input(anEventId.value()));

        // then
        waitUntil(() -> allTicketsCancelled(anEventId, 1));
    }

    private boolean allTicketsCancelled(final EventId anEventId, final int expectedSize) {
        final var tickets = ticketRepository.ticketsByEventId(anEventId);
        return tickets.size() == expectedSize
                && tickets.stream().allMatch(it -> it.status() == TicketStatus.CANCELLED);
    }

    private void waitUntil(final BooleanSupplier condition) {
        final var deadline = Instant.now().plus(TIMEOUT);
        while (Instant.now().isBefore(deadline)) {
            if (condition.getAsBoolean()) {
                return;
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                Assertions.fail("Interrupted while waiting for the async flow");
            }
        }
        Assertions.fail("The async flow was not completed in " + TIMEOUT);
    }
}
