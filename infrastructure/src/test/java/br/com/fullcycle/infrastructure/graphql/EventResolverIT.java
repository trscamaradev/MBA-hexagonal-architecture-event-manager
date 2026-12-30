package br.com.fullcycle.infrastructure.graphql;

import br.com.fullcycle.IntegrationTest;
import br.com.fullcycle.domain.event.Event;
import br.com.fullcycle.domain.event.EventId;
import br.com.fullcycle.domain.event.EventRepository;
import br.com.fullcycle.domain.partner.Partner;
import br.com.fullcycle.domain.partner.PartnerRepository;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.graphql.tester.AutoConfigureGraphQlTester;
import org.springframework.graphql.test.tester.GraphQlTester;

@AutoConfigureGraphQlTester
class EventResolverIT extends IntegrationTest {

    private static final String EVENT_OF_ID = """
            query($id: ID!) { eventOfId(id: $id) { id name date totalSpots status } }
            """;

    private static final String CANCEL_EVENT = """
            mutation($id: ID!) { cancelEvent(id: $id) { id status } }
            """;

    @Autowired
    private GraphQlTester tester;

    @Autowired
    private EventRepository eventRepository;

    @Autowired
    private PartnerRepository partnerRepository;

    private Partner aPartner;

    @BeforeEach
    void setUp() {
        eventRepository.deleteAll();
        partnerRepository.deleteAll();
        aPartner = partnerRepository.create(Partner.newPartner("John Doe", "41.536.538/0001-00", "john.doe@gmail.com"));
    }

    @Test
    @DisplayName("Deve consultar e cancelar um evento via GraphQL")
    public void testCancelAndGetEvent() {
        final var eventId = eventRepository.create(Event.newEvent("Disney on Ice", "2021-01-01", 10, aPartner)).eventId().value();

        tester.document(EVENT_OF_ID).variable("id", eventId).execute()
                .path("eventOfId.id").entity(String.class).isEqualTo(eventId)
                .path("eventOfId.name").entity(String.class).isEqualTo("Disney on Ice")
                .path("eventOfId.date").entity(String.class).isEqualTo("2021-01-01")
                .path("eventOfId.totalSpots").entity(Integer.class).isEqualTo(10)
                .path("eventOfId.status").entity(String.class).isEqualTo("ACTIVE");

        tester.document(CANCEL_EVENT).variable("id", eventId).execute()
                .path("cancelEvent.id").entity(String.class).isEqualTo(eventId)
                .path("cancelEvent.status").entity(String.class).isEqualTo("CANCELLED");

        tester.document(EVENT_OF_ID).variable("id", eventId).execute()
                .path("eventOfId.status").entity(String.class).isEqualTo("CANCELLED");
    }

    @Test
    @DisplayName("Deve retornar nulo ao consultar um evento não existente via GraphQL")
    public void testGetEventWhenDoesntExists() {
        tester.document(EVENT_OF_ID).variable("id", EventId.unique().value()).execute()
                .path("eventOfId").valueIsNull();
    }

    @Test
    @DisplayName("Deve retornar erro ao cancelar um evento já cancelado via GraphQL")
    public void testCancelEventTwice() {
        final var eventId = eventRepository.create(Event.newEvent("Disney on Ice", "2021-01-01", 10, aPartner)).eventId().value();

        tester.document(CANCEL_EVENT).variable("id", eventId).executeAndVerify();

        tester.document(CANCEL_EVENT).variable("id", eventId).execute()
                .errors()
                .satisfy(errors -> Assertions.assertEquals(1, errors.size()));
    }

    @Test
    @DisplayName("Deve continuar criando evento via GraphQL")
    public void testCreateEvent() {
        final var document = """
                mutation($partnerId: ID) {
                    createEvent(input: { name: "Disney on Ice", date: "2021-01-01", totalSpots: 10, partnerId: $partnerId }) {
                        id name date totalSpots
                    }
                }
                """;

        tester.document(document).variable("partnerId", aPartner.partnerId().value()).execute()
                .path("createEvent.id").hasValue()
                .path("createEvent.name").entity(String.class).isEqualTo("Disney on Ice");
    }
}
