---
agent: 'GitHub Copilot'
---
Você deve implementar uma nova feature de cancelamento de eventos neste projeto, respeitando rigorosamente a arquitetura, padrões, nomenclaturas e convenções já existentes no código.

## Contexto

Este é um projeto Java 17 com Gradle, organizado em módulos de domínio, aplicação e infraestrutura, utilizando conceitos de Hexagonal Architecture e Clean Architecture.

A feature deve permitir que um parceiro cancele um evento. Ao cancelar o evento:

1. O evento deve mudar seu estado para cancelado.
2. O evento deve deixar de aceitar novas inscrições/reservas.
3. O agregado `Event` deve registrar um evento de domínio `EventCancelled`.
4. Esse evento deve seguir o fluxo existente de outbox + relay + fila.
5. Um consumidor deve reagir ao `EventCancelled`.
6. A reação deve executar um caso de uso responsável por cancelar todos os ingressos já existentes daquele evento.
7. O agregado `Event` nunca deve acessar ou manipular diretamente o agregado `Ticket`.
8. O cancelamento dos ingressos não pode acontecer de forma síncrona dentro do comando de cancelamento do evento.
9. Deve ser possível consultar um evento por ID e visualizar seu status.
10. A feature deve estar disponível tanto via REST quanto via GraphQL.
11. A implementação deve possuir testes de domínio, casos de uso, infraestrutura e um teste ponta a ponta do fluxo assíncrono.

## Regra arquitetural principal

O ponto mais importante desta implementação é o desacoplamento entre os agregados `Event` e `Ticket`.

NÃO faça:

```text
CancelEventUseCase
    -> Event
    -> TicketRepository
    -> cancela tickets diretamente
```

NÃO faça:

```text
Event
    -> Ticket
```

O fluxo obrigatório deve ser:

```text
CancelEventUseCase
        |
        v
     Event.cancel()
        |
        v
 EventCancelled
        |
        v
      Outbox
        |
        v
   OutboxRelay
        |
        v
      Queue
        |
        v
ConsumerQueueGateway
        |
        v
CancelEventTicketsUseCase
        |
        v
TicketRepository
        |
        v
Ticket.cancel()
```

Utilize como referência o fluxo assíncrono que já existe no projeto, especialmente o fluxo:

```text
EventTicketReserved
    -> Outbox
    -> OutboxRelay
    -> QueueGateway
    -> ConsumerQueueGateway
    -> CreateTicketForCustomerUseCase
```

A nova implementação deve espelhar esse padrão existente, alterando apenas o necessário para suportar o cancelamento.

## Etapa 1 — Antes de implementar

Primeiro analise o projeto inteiro e identifique:

* estrutura dos módulos;
* agregado `Event`;
* agregado `Ticket`;
* `TicketStatus`;
* `DomainEvent`;
* eventos de domínio existentes;
* `EventTicketReserved`;
* `TicketCreated`;
* `EventDatabaseRepository`;
* `TicketRepository`;
* repositório in-memory utilizado pelos testes;
* `OutboxRelay`;
* `QueueGateway`;
* `ConsumerQueueGateway`;
* `Presenter`;
* `CustomerController`;
* `EventController`;
* `EventResolver`;
* `schema.gqls`;
* `UseCaseConfig`;
* testes existentes.

Não crie uma nova arquitetura.

Não reorganize o projeto.

Não substitua padrões existentes.

A implementação deve ser uma extensão do código atual.

Sempre que houver dúvida sobre como implementar alguma coisa, procure primeiro um exemplo equivalente já existente no projeto e siga o padrão encontrado.

---

# 1. Domínio — Event

Evolua o agregado `Event` para possuir estado de cancelamento.

O evento deve possuir, no mínimo, os estados necessários para representar:

```text
ACTIVE
CANCELLED
```

O domínio deve possuir um método semelhante a:

```java
event.cancel()
```

Esse método deve:

* alterar o estado do evento para cancelado;
* impedir que o evento seja cancelado duas vezes;
* lançar `ValidationException` quando já estiver cancelado;
* registrar o evento de domínio `EventCancelled`.

O agregado deve continuar completamente independente de Spring, JPA ou qualquer outro framework.

Nenhuma anotação de infraestrutura deve ser adicionada ao módulo `domain`.

## EventCancelled

Criar:

```text
EventCancelled
```

como `record` implementando `DomainEvent`, seguindo exatamente o padrão dos eventos de domínio existentes.

O tipo do evento deve ser:

```text
event.cancelled
```

Tenha cuidado para que o tipo não gere conflito com o roteamento dos demais eventos existentes.

O evento deve carregar as informações mínimas necessárias para que o consumidor consiga identificar o evento cancelado e executar a cascata de cancelamento dos ingressos.

Utilize como referência a implementação de `EventTicketReserved`.

## Reserva de evento cancelado

Alterar `Event.reserveTicket(...)`.

Se o evento estiver cancelado, uma nova reserva deve ser rejeitada com:

```text
Event is cancelled
```

utilizando o mesmo mecanismo de `ValidationException` já adotado pelo projeto.

---

# 2. Persistência do Event

Atualizar a persistência do estado do evento.

Verificar:

* entidade JPA `EventEntity`;
* mapeamento domínio -> entidade;
* mapeamento entidade -> domínio;
* método `restore`;
* repository correspondente.

O estado de cancelamento deve ser persistido.

O domínio não pode conhecer JPA.

A entidade de domínio e a entidade JPA devem continuar separadas.

---

# 3. CancelEventUseCase

Criar:

```text
CancelEventUseCase
```

no módulo `application`, dentro do contexto de evento.

O caso de uso deve possuir seus próprios:

```text
Input
Output
```

preferencialmente como `records`, seguindo a anatomia dos casos de uso existentes.

O caso de uso NÃO deve retornar diretamente o agregado.

Fluxo:

```text
Input
  |
  v
buscar Event por ID
  |
  +-- não encontrado -> ValidationException("Event not found")
  |
  v
event.cancel()
  |
  v
persistir Event
  |
  v
Output
```

Regras:

### Evento inexistente

Lançar:

```text
Event not found
```

### Evento já cancelado

Lançar:

```text
Event already cancelled
```

### Evento ativo

Cancelar normalmente, persistir o novo estado e garantir que o `EventCancelled` registrado no agregado seja disponibilizado através de `allDomainEvents()` para que o fluxo de outbox existente consiga publicá-lo.

IMPORTANTE:

`CancelEventUseCase` NÃO deve buscar tickets.

`CancelEventUseCase` NÃO deve cancelar tickets.

`CancelEventUseCase` NÃO deve conhecer `TicketRepository`.

A cascata deve ocorrer exclusivamente pelo evento de domínio.

---

# 4. Cancelamento dos Tickets

Evoluir o agregado `Ticket`.

Adicionar:

```text
CANCELLED
```

ao `TicketStatus`.

Adicionar método de domínio semelhante a:

```java
ticket.cancel()
```

O método deve ser idempotente.

Ou seja:

```text
ACTIVE -> CANCELLED
CANCELLED -> CANCELLED
```

Cancelar um ticket já cancelado não deve quebrar o processamento.

---

# 5. TicketRepository

Estender a porta de saída de tickets para permitir buscar todos os tickets pertencentes a um determinado evento.

Adicionar uma operação equivalente a:

```java
ticketsByEventId(eventId)
```

ou seguir a nomenclatura exata encontrada no projeto.

Implementar essa operação nos dois adapters:

1. repositório in-memory utilizado pelos testes;
2. repositório de banco utilizado pela infraestrutura.

No adapter JPA, criar a query correspondente seguindo o padrão já existente.

Não introduzir dependência de infraestrutura no módulo `application`.

---

# 6. CancelEventTicketsUseCase

Criar um caso de uso:

```text
CancelEventTicketsUseCase
```

no contexto de tickets.

Esse caso de uso será acionado exclusivamente como reação ao evento:

```text
EventCancelled
```

Ele deve:

1. receber o ID do evento;
2. buscar os tickets desse evento através da porta `TicketRepository`;
3. chamar `ticket.cancel()` em cada ticket;
4. persistir as alterações.

A operação deve ser idempotente.

Se o evento for processado novamente pela fila, os tickets já cancelados não devem gerar erro.

O caso de uso deve possuir `Input` e `Output` próprios, seguindo os padrões existentes.

---

# 7. ConsumerQueueGateway

Estender o `ConsumerQueueGateway`.

Adicionar o roteamento do evento:

```text
event.cancelled
```

para:

```text
CancelEventTicketsUseCase
```

O roteamento deve seguir o padrão utilizado atualmente para:

```text
EventTicketReserved
TicketCreated
```

Tenha atenção especial para a forma como os tipos de evento são identificados no código atual.

Não implemente um mecanismo novo de roteamento se o projeto já possui um padrão estabelecido.

---

# 8. Outbox e fluxo assíncrono

Não crie uma implementação paralela de outbox.

Utilize a infraestrutura existente.

Quando o `Event` for persistido após `event.cancel()`, o `EventCancelled` registrado em `allDomainEvents()` deve seguir automaticamente o mecanismo já existente:

```text
Event
 -> allDomainEvents()
 -> EventDatabaseRepository
 -> outbox
 -> OutboxRelay
 -> QueueGateway
 -> ConsumerQueueGateway
 -> CancelEventTicketsUseCase
```

O objetivo é que o cancelamento dos ingressos aconteça fora do fluxo síncrono do comando.

---

# 9. Consulta de evento

Criar:

```text
GetEventByIdUseCase
```

no módulo `application`.

Esse caso de uso deve consultar um evento pelo ID e retornar um `Output` próprio contendo os dados necessários para apresentação, incluindo o estado atual:

```text
ACTIVE
CANCELLED
```

O caso de uso não deve conhecer HTTP, GraphQL, JSON ou qualquer formato de apresentação.

---

# 10. Presenter

Implementar o padrão `Presenter`, seguindo exatamente o modelo já utilizado pelo `GetCustomerByIdUseCase`.

Devem existir pelo menos dois presenters para o mesmo `Output`.

## Presenter completo

Deve retornar uma representação contendo:

```text
id
name
date
totalSpots
status
```

## Presenter público

Deve retornar somente:

```json
{
  "id": "...",
  "status": "ACTIVE"
}
```

ou:

```json
{
  "id": "...",
  "status": "CANCELLED"
}
```

Os dois presenters devem responder HTTP 404 quando o evento não existir.

O caso de uso deve ser executado utilizando o padrão:

```text
useCase.execute(input, presenter)
```

O controller deve decidir qual presenter utilizar.

Utilizar o mesmo mecanismo baseado no header:

```text
X-Public
```

já utilizado pelo `CustomerController`.

---

# 11. REST

Evoluir:

```text
EventController
```

para expor:

## Cancelamento

```http
POST /events/{id}/cancel
```

Sucesso:

```http
200 OK
```

com resposta equivalente a:

```json
{
  "id": "f3b6...",
  "status": "CANCELLED"
}
```

Para `ValidationException`, seguir o padrão já existente no projeto, incluindo HTTP 422.

## Consulta

```http
GET /events/{id}
```

Sem `X-Public`:

```json
{
  "id": "f3b6...",
  "name": "Disney on Ice",
  "date": "2021-01-01",
  "totalSpots": 100,
  "status": "ACTIVE"
}
```

Com:

```http
X-Public: true
```

retornar:

```json
{
  "id": "f3b6...",
  "status": "ACTIVE"
}
```

Para evento inexistente:

```text
404 Not Found
```

sem corpo de erro, seguindo o comportamento existente do `GetCustomerById`.

---

# 12. GraphQL

Evoluir:

```text
EventResolver
```

e:

```text
resources/graphql/schema.gqls
```

Adicionar a mutation:

```graphql
cancelEvent(id: ID!): CancelEventResult!
```

Com resultado equivalente a:

```graphql
type CancelEventResult {
    id: ID!
    status: String!
}
```

Adicionar a query:

```graphql
eventOfId(id: ID!): Event
```

O type `Event` deve possuir:

```graphql
status: String
```

como campo opcional.

IMPORTANTE:

O `Event` já é utilizado pela criação de eventos. Não quebrar as operações GraphQL existentes.

Adicionar `status` como campo opcional, a menos que a implementação existente seja alterada de forma segura para sempre fornecer esse valor.

O cancelamento deve retornar um resultado próprio e enxuto, não reutilizar obrigatoriamente o `Event` completo.

---

# 13. Configuração dos Use Cases

Atualizar:

```text
UseCaseConfig
```

registrando os novos casos de uso como beans.

Verificar todas as dependências necessárias e seguir exatamente o padrão de composição existente.

Não criar instanciação manual de casos de uso nos controllers ou resolvers.

---

# 14. Testes de domínio

Criar testes cobrindo:

## Event

* cancelar evento ativo;
* verificar mudança de estado;
* verificar registro de `EventCancelled` em `allDomainEvents()`;
* tentar cancelar evento já cancelado;
* tentar reservar ticket em evento cancelado.

## Ticket

* cancelar ticket ativo;
* verificar `CANCELLED`;
* cancelar ticket já cancelado;
* garantir comportamento idempotente.

---

# 15. Testes dos casos de uso

Utilizar os repositories in-memory existentes.

Seguir o padrão de testes atual, especialmente:

```text
given / when / then
```

Cobrir:

### CancelEventUseCase

* evento existente e ativo;
* evento inexistente;
* evento já cancelado.

### CancelEventTicketsUseCase

* evento com múltiplos tickets;
* todos os tickets terminam como `CANCELLED`;
* tickets já cancelados continuam válidos;
* processamento repetido não quebra.

### GetEventByIdUseCase

* evento existente;
* evento inexistente;
* estado ACTIVE;
* estado CANCELLED.

---

# 16. Testes de infraestrutura

Criar testes utilizando a infraestrutura real de teste e o banco em memória já utilizado pelo projeto.

Validar:

* persistência do status do evento;
* restauração do evento com status correto;
* busca de tickets por `eventId`;
* persistência do status `CANCELLED` dos tickets.

Não criar infraestrutura de teste paralela se já existir uma infraestrutura apropriada no projeto.

---

# 17. Teste ponta a ponta do fluxo assíncrono

Este é um requisito crítico.

Criar pelo menos um teste que comprove o fluxo completo:

```text
EventCancelled
   ↓
ConsumerQueueGateway
   ↓
CancelEventTicketsUseCase
   ↓
TicketRepository
   ↓
Ticket.cancel()
   ↓
tickets CANCELLED
```

O teste não pode simplesmente chamar:

```text
CancelEventTicketsUseCase
```

diretamente e considerar isso suficiente.

O teste deve disparar o evento através do caminho real de mensageria utilizado pelo projeto, por exemplo:

```text
publicando o JSON de EventCancelled no ConsumerQueueGateway
```

ou, preferencialmente se compatível com a infraestrutura existente:

```text
Event.cancel()
 -> persistência
 -> outbox
 -> relay
 -> fila
 -> consumer
```

Depois disso, verificar por asserção que todos os tickets daquele evento estão:

```text
CANCELLED
```

Também deve ser possível demonstrar que tickets de outro evento não foram alterados.

---

# 18. Regressão

Executar toda a suíte existente.

Nenhuma funcionalidade anterior pode ser quebrada.

Especialmente verificar:

* criação de eventos;
* reservas;
* criação assíncrona de tickets;
* GraphQL existente;
* REST existente;
* presenters existentes;
* fluxo de outbox;
* testes existentes.

---

# 19. Restrições obrigatórias

Não violar nenhuma das seguintes regras:

1. `domain` não pode depender de Spring/JPA/framework.
2. `application` não pode depender de infraestrutura.
3. Casos de uso devem depender de portas/interfaces.
4. Casos de uso devem possuir Input/Output próprios.
5. `Event` não pode conhecer `Ticket`.
6. `CancelEventUseCase` não pode cancelar tickets diretamente.
7. Cancelamento dos tickets deve ocorrer através de `EventCancelled`.
8. O evento deve trafegar pelo mecanismo de outbox/fila existente.
9. Persistência deve manter domínio separado de entidades JPA.
10. Consulta deve utilizar presenters.
11. REST e GraphQL devem utilizar os casos de uso, não duplicar regras de negócio.
12. Não criar uma arquitetura paralela.
13. Não reescrever partes não relacionadas do projeto.
14. Não adicionar funcionalidades fora do escopo.

---

# 20. Fora de escopo

Não implementar:

* reembolso;
* pagamento;
* autenticação/autorização nova;
* notificações;
* e-mail;
* push;
* frontend;
* troca de banco;
* troca de fila;
* nova infraestrutura de mensageria;
* tratamento especial para tickets que ainda estejam em trânsito no momento exato do cancelamento.

A cascata deve atuar sobre os tickets já existentes do evento.

---

# 21. Critérios finais de validação

Antes de considerar a implementação concluída, verificar todos os itens abaixo:

* `Event` possui estado ACTIVE/CANCELLED.
* `Event.cancel()` funciona e registra `EventCancelled`.
* Não é possível cancelar duas vezes.
* Não é possível reservar ticket em evento cancelado.
* `EventCancelled` implementa `DomainEvent`.
* `TicketStatus` possui `CANCELLED`.
* `Ticket.cancel()` é idempotente.
* Existe `CancelEventUseCase`.
* Existe `CancelEventTicketsUseCase`.
* Existe `GetEventByIdUseCase`.
* Existe busca de tickets por evento.
* Busca de tickets funciona no in-memory.
* Busca de tickets funciona no JPA.
* `ConsumerQueueGateway` roteia `event.cancelled`.
* O cancelamento dos tickets é assíncrono.
* O `CancelEventUseCase` não conhece `TicketRepository`.
* O `Event` não conhece `Ticket`.
* Existem dois presenters para consulta do evento.
* `X-Public` alterna a representação.
* REST possui cancelamento e consulta.
* GraphQL possui cancelamento e consulta.
* GraphQL mantém compatibilidade com operações existentes.
* Novos casos de uso estão registrados no `UseCaseConfig`.
* Existem testes de domínio.
* Existem testes de casos de uso.
* Existem testes de infraestrutura.
* Existe teste ponta a ponta do fluxo assíncrono.
* A suíte antiga continua passando.
* Não existem dependências de framework no domínio.
* Não foram adicionadas alterações fora do escopo.

## Forma de trabalho

Implemente de maneira incremental.

Antes de criar cada classe ou alterar cada componente, procure no projeto um equivalente existente e siga seu padrão.

Não invente abstrações desnecessárias.

Não altere nomes ou estruturas existentes sem necessidade.

Preserve o máximo possível da implementação original.

Ao finalizar, execute a suíte completa de testes e corrija regressões.

Também revise o diff final procurando:

* código duplicado;
* dependências indevidas entre camadas;
* regras de negócio em controllers/resolvers;
* acesso direto à infraestrutura pelos casos de uso;
* chamadas síncronas entre `Event` e `Ticket`;
* quebra de APIs existentes;
* alterações fora do escopo.

O resultado esperado é uma implementação completa da feature de cancelamento de eventos, seguindo a arquitetura e os padrões já estabelecidos no projeto, e não uma reimplementação ou simplificação da arquitetura existente.
