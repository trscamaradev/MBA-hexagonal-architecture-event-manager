package br.com.fullcycle.infrastructure.repositories;

import br.com.fullcycle.IntegrationTest;
import br.com.fullcycle.application.ticket.CancelEventTicketsUseCase;
import br.com.fullcycle.domain.customer.CustomerId;
import br.com.fullcycle.domain.event.EventId;
import br.com.fullcycle.domain.event.ticket.Ticket;
import br.com.fullcycle.domain.event.ticket.TicketRepository;
import br.com.fullcycle.domain.event.ticket.TicketStatus;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.Set;
import java.util.stream.Collectors;

class TicketDatabaseRepositoryIT extends IntegrationTest {

    @Autowired
    private TicketRepository ticketRepository;

    @Autowired
    private CancelEventTicketsUseCase cancelEventTicketsUseCase;

    @BeforeEach
    void setUp() {
        ticketRepository.deleteAll();
    }

    @Test
    @DisplayName("Deve buscar somente os tickets do evento")
    public void testTicketsByEventId() {
        // given
        final var anEventId = EventId.unique();
        final var ticketOne = ticketRepository.create(Ticket.newTicket(CustomerId.unique(), anEventId));
        final var ticketTwo = ticketRepository.create(Ticket.newTicket(CustomerId.unique(), anEventId));
        ticketRepository.create(Ticket.newTicket(CustomerId.unique(), EventId.unique()));

        // when
        final var actualTickets = ticketRepository.ticketsByEventId(anEventId);

        // then
        Assertions.assertEquals(2, actualTickets.size());
        Assertions.assertEquals(
                Set.of(ticketOne.ticketId(), ticketTwo.ticketId()),
                actualTickets.stream().map(Ticket::ticketId).collect(Collectors.toSet())
        );
    }

    @Test
    @DisplayName("Deve retornar vazio quando o evento não possui tickets")
    public void testTicketsByEventIdWhenEventHasNoTickets() {
        Assertions.assertTrue(ticketRepository.ticketsByEventId(EventId.unique()).isEmpty());
    }

    @Test
    @DisplayName("Deve persistir o cancelamento dos tickets e ser idempotente")
    public void testCancelEventTickets() {
        // given
        final var anEventId = EventId.unique();
        final var aTicket = ticketRepository.create(Ticket.newTicket(CustomerId.unique(), anEventId));
        final var input = new CancelEventTicketsUseCase.Input(anEventId.value());

        // when
        cancelEventTicketsUseCase.execute(input);
        Assertions.assertDoesNotThrow(() -> cancelEventTicketsUseCase.execute(input));

        // then
        Assertions.assertEquals(TicketStatus.CANCELLED, ticketRepository.ticketOfId(aTicket.ticketId()).get().status());
        Assertions.assertEquals(1, ticketRepository.ticketsByEventId(anEventId).size());
    }
}
