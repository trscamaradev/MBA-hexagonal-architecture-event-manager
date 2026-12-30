# Plataforma de ingressos: cancelamento de evento

Projeto do MBA Full Cycle em Arquitetura Hexagonal e Clean Architecture. Parceiros criam eventos, clientes se inscrevem e os ingressos são gerados de forma assíncrona. Este repositório acrescenta o **cancelamento de evento**: o evento para de aceitar inscrições e todos os seus ingressos são cancelados em reação a um evento de domínio.

Base: [devfullcycle/MBA-hexagonal-architecture](https://github.com/devfullcycle/MBA-hexagonal-architecture), branch `clean-arch`.

## Onde a cascata acontece

`Event.cancel()` registra o evento de domínio **`EventCancelled`** (`type` = `event.cancelled`). O `EventDatabaseRepository` grava o evento cancelado e a mensagem na tabela **`outbox`**, na mesma transação. O **`OutboxRelay`** lê a outbox a cada 2 segundos e publica o JSON no `QueueGateway`. O **`ConsumerQueueGateway`** reconhece o tipo e executa o **`CancelEventTicketsUseCase`**, que busca os ingressos do evento e cancela cada um. O agregado `Event` não conhece `Ticket`, e o comando de cancelamento responde antes de os ingressos serem alterados.

## Fluxo do cancelamento

```mermaid
flowchart TD
    REST["REST<br/>POST /events/{id}/cancel"] --> UC["CancelEventUseCase"]
    GQL["GraphQL<br/>mutation cancelEvent"] --> UC
    UC --> FOUND{"Evento existe?"}
    FOUND -- Não --> E1["ValidationException<br/>Event not found"]
    FOUND -- Sim --> ACTIVE{"Está ativo?"}
    ACTIVE -- Não --> E2["ValidationException<br/>Event already cancelled"]
    ACTIVE -- Sim --> CANCEL["Event.cancel()<br/>status CANCELLED<br/>registra EventCancelled"]
    CANCEL --> TX[("Mesma transação<br/>events + outbox")]
    TX --> RESP["Resposta ao cliente<br/>id e status CANCELLED"]
    TX -. "a cada 2 s" .-> RELAY["OutboxRelay"]
    RELAY --> QUEUE["ConsumerQueueGateway<br/>event.cancelled"]
    QUEUE --> UC2["CancelEventTicketsUseCase"]
    UC2 --> FIND["TicketRepository<br/>ticketsByEventId"]
    FIND --> TICKET["Ticket.cancel()<br/>em cada ingresso"]
    TICKET --> DB[("tickets<br/>status CANCELLED")]
```

A linha tracejada separa o comando síncrono da reação assíncrona.

### Sequência da inscrição ao cancelamento

```mermaid
sequenceDiagram
    actor Cliente
    actor Parceiro
    participant API as REST ou GraphQL
    participant App as Casos de uso
    participant DB as Banco e outbox
    participant Relay as OutboxRelay
    participant Fila as ConsumerQueueGateway

    Cliente->>API: Inscrever no evento
    API->>App: SubscribeCustomerToEventUseCase
    App->>DB: Salva evento e EventTicketReserved
    Relay->>DB: Lê mensagens não publicadas
    Relay->>Fila: event-ticket.reserved
    Fila->>App: CreateTicketForCustomerUseCase
    App->>DB: Cria ingresso PENDING

    Parceiro->>API: Cancelar evento
    API->>App: CancelEventUseCase
    App->>DB: Salva evento CANCELLED e EventCancelled
    API-->>Parceiro: id e status CANCELLED
    Relay->>DB: Lê mensagens não publicadas
    Relay->>Fila: event.cancelled
    Fila->>App: CancelEventTicketsUseCase
    App->>DB: Ingressos passam a CANCELLED
```

## Fluxo da consulta por id

O caso de uso devolve sempre o mesmo `Output`. O controller escolhe o presenter pelo header `X-Public`, e o presenter decide a representação.

```mermaid
flowchart LR
    GET["GET /events/{id}"] --> H{"Header X-Public?"}
    H -- Ausente --> P1["GetEventByIdResponseEntity"]
    H -- Presente --> P2["PublicGetEventByIdResponseEntity"]
    P1 --> UC["GetEventByIdUseCase<br/>execute(input, presenter)"]
    P2 --> UC
    UC --> F{"Evento existe?"}
    F -- Não --> N["404 sem corpo"]
    F -- "Sim, completo" --> A["id, name, date,<br/>totalSpots, status"]
    F -- "Sim, público" --> B["id, status"]
```

## Regras de negócio

| Situação | Resultado |
| --- | --- |
| Cancelar evento ativo | Evento `CANCELLED` e `EventCancelled` registrado |
| Cancelar evento inexistente | `ValidationException`: `Event not found` |
| Cancelar evento já cancelado | `ValidationException`: `Event already cancelled` |
| Inscrever cliente em evento cancelado | `ValidationException`: `Event is cancelled` |
| Reprocessar a cascata | Sem erro; os ingressos continuam `CANCELLED` |
| Consultar evento inexistente | REST: 404 sem corpo. GraphQL: `null` |

A cascata age sobre os ingressos que já existem. Ingressos ainda em trânsito na fila no instante do cancelamento estão fora do escopo do desafio.

## Arquitetura

| Módulo | Responsabilidade | Peças da feature |
| --- | --- | --- |
| `domain` | Regras e portas, sem framework | `Event`, `EventStatus`, `EventCancelled`, `Ticket`, `TicketStatus`, `TicketRepository` |
| `application` | Casos de uso, dependentes só de portas | `CancelEventUseCase`, `GetEventByIdUseCase`, `CancelEventTicketsUseCase` |
| `infrastructure` | Drivers e adapters (Spring, JPA, GraphQL) | `EventController`, `EventResolver`, presenters, `ConsumerQueueGateway`, repositórios de banco |

As dependências apontam para dentro: `infrastructure` → `application` → `domain`. As entidades JPA (`EventEntity`, `TicketEntity`) ficam separadas das entidades de domínio, com mapeamento explícito.

## Como executar

Pré-requisitos: Java 17 e Docker.

```bash
docker compose up -d                  # MySQL em localhost:3306
./gradlew :infrastructure:bootRun     # API em http://localhost:8080
```

O GraphiQL fica em `http://localhost:8080/graphiql`.

> **Banco criado antes desta feature:** o Hibernate cria `tickets.status` como `ENUM` e não acrescenta valores a uma coluna existente. Recrie o banco com `docker compose down -v && docker compose up -d` (apaga os dados) ou execute:
>
> ```sql
> ALTER TABLE tickets MODIFY status ENUM('CANCELLED','PAID','PENDING','PROCESSING');
> ```

## Como rodar os testes

```bash
./gradlew test                    # toda a suíte
./gradlew :domain:test            # regras de domínio
./gradlew :application:test       # casos de uso com repositórios em memória
./gradlew :infrastructure:test    # integração com Spring e H2
./gradlew :infrastructure:test --tests '*EventCancelledFlowIT'    # fluxo assíncrono
```

Os testes não precisam do Docker.

| Teste | O que comprova |
| --- | --- |
| `EventTest`, `TicketTest` | Cancelamento, proibição de cancelar duas vezes ou reservar, registro do evento de domínio |
| `CancelEventUseCaseTest`, `GetEventByIdUseCaseTest`, `CancelEventTicketsUseCaseTest`, `SubscribeCustomerToEventUseCaseTest` | Caminhos felizes e de erro com repositórios em memória |
| `EventDatabaseRepositoryIT`, `TicketDatabaseRepositoryIT` | Persistência do estado, gravação na outbox e busca de ingressos por evento |
| `EventControllerTest`, `EventResolverIT` | Contratos REST e GraphQL |
| `EventCancelledFlowIT` | Ponta a ponta: publicação direta na fila e caminho completo por outbox e relay |

## API

### REST

```bash
# Criar parceiro e evento
curl -X POST localhost:8080/partners -H 'Content-Type: application/json' \
  -d '{"name":"Disney","cnpj":"41.536.538/0001-00","email":"disney@gmail.com"}'
curl -X POST localhost:8080/events -H 'Content-Type: application/json' \
  -d '{"name":"Disney on Ice","date":"2021-01-01","totalSpots":100,"partnerId":"<PARTNER_ID>"}'

# Criar cliente e inscrever
curl -X POST localhost:8080/customers -H 'Content-Type: application/json' \
  -d '{"name":"John Doe","cpf":"123.456.789-01","email":"john@gmail.com"}'
curl -X POST localhost:8080/events/<EVENT_ID>/subscribe -H 'Content-Type: application/json' \
  -d '{"customerId":"<CUSTOMER_ID>"}'

# Consultar: representação completa e pública
curl localhost:8080/events/<EVENT_ID>
curl -H 'X-Public: true' localhost:8080/events/<EVENT_ID>

# Cancelar
curl -X POST localhost:8080/events/<EVENT_ID>/cancel
```

| Operação | Sucesso | Erro |
| --- | --- | --- |
| `POST /events/{id}/cancel` | 200 `{"id":"...","status":"CANCELLED"}` | 422 com a mensagem em texto |
| `GET /events/{id}` | 200 `{"id","name","date","totalSpots","status"}` | 404 sem corpo |
| `GET /events/{id}` com `X-Public` | 200 `{"id","status"}` | 404 sem corpo |

### GraphQL

```graphql
mutation {
  cancelEvent(id: "<EVENT_ID>") { id status }
}

query {
  eventOfId(id: "<EVENT_ID>") { id name date totalSpots status }
}
```

`status` é opcional no type `Event` para manter o `createEvent` compatível; nele o campo volta `null`.
