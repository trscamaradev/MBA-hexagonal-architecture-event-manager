package br.com.fullcycle.application.ticket;

import br.com.fullcycle.application.repository.InMemoryTicketRepository;
import br.com.fullcycle.domain.customer.CustomerId;
import br.com.fullcycle.domain.event.EventId;
import br.com.fullcycle.domain.event.ticket.Ticket;
import br.com.fullcycle.domain.event.ticket.TicketStatus;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CancelEventTicketsUseCaseTest {

    @Test
    @DisplayName("Deve cancelar somente os tickets do evento")
    public void testCancelTickets() {
        // given
        final var expectedCancelledTickets = 2;
        final var anEventId = EventId.unique();

        final var ticketRepository = new InMemoryTicketRepository();
        final var ticketOne = ticketRepository.create(Ticket.newTicket(CustomerId.unique(), anEventId));
        final var ticketTwo = ticketRepository.create(Ticket.newTicket(CustomerId.unique(), anEventId));
        final var otherEventTicket = ticketRepository.create(Ticket.newTicket(CustomerId.unique(), EventId.unique()));

        // when
        final var useCase = new CancelEventTicketsUseCase(ticketRepository);
        final var output = useCase.execute(new CancelEventTicketsUseCase.Input(anEventId.value()));

        // then
        Assertions.assertEquals(anEventId.value(), output.eventId());
        Assertions.assertEquals(expectedCancelledTickets, output.cancelledTickets());
        Assertions.assertEquals(TicketStatus.CANCELLED, ticketRepository.ticketOfId(ticketOne.ticketId()).get().status());
        Assertions.assertEquals(TicketStatus.CANCELLED, ticketRepository.ticketOfId(ticketTwo.ticketId()).get().status());
        Assertions.assertEquals(TicketStatus.PENDING, ticketRepository.ticketOfId(otherEventTicket.ticketId()).get().status());
    }

    @Test
    @DisplayName("Reprocessar o cancelamento dos tickets deve ser idempotente")
    public void testCancelTicketsTwice() {
        // given
        final var anEventId = EventId.unique();

        final var ticketRepository = new InMemoryTicketRepository();
        final var aTicket = ticketRepository.create(Ticket.newTicket(CustomerId.unique(), anEventId));

        final var input = new CancelEventTicketsUseCase.Input(anEventId.value());

        // when
        final var useCase = new CancelEventTicketsUseCase(ticketRepository);
        useCase.execute(input);
        Assertions.assertDoesNotThrow(() -> useCase.execute(input));

        // then
        Assertions.assertEquals(1, ticketRepository.ticketsByEventId(anEventId).size());
        Assertions.assertEquals(TicketStatus.CANCELLED, ticketRepository.ticketOfId(aTicket.ticketId()).get().status());
    }

    @Test
    @DisplayName("Não deve falhar quando o evento não possui tickets")
    public void testCancelTicketsWhenEventHasNoTickets() {
        // given
        final var anEventId = EventId.unique().value();

        // when
        final var useCase = new CancelEventTicketsUseCase(new InMemoryTicketRepository());
        final var output = useCase.execute(new CancelEventTicketsUseCase.Input(anEventId));

        // then
        Assertions.assertEquals(0, output.cancelledTickets());
    }
}
