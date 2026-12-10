# Projeto 3 — Integração de Sistemas com mensagens (Jakarta Messaging)

Ana Malva e Carolina Picado

Sistema de gestão de publicações (dados do Projeto 2) em que **toda a comunicação entre os nós é feita por mensagens JMS**:

- **cliente** (investigador) — lista títulos, propõe publicações e marca favoritas;
- **admin** (administrador, só um) — lista títulos e propostas pendentes, aprova, rejeita, remove e vê o top N de favoritas;
- **servidor** — Message-Driven Beans no WildFly; é o único nó com acesso à base de dados (JPA).

Não há autenticação dos investigadores: cada um identifica-se pelo nome ao arrancar o cliente.

---

## 1. Estrutura

```
Projeto3_Intergracao_Sistemas/
├── pom.xml         projeto Maven principal (compila os 4 módulos)
├── protocol/       Protocol.java: nomes JNDI, operações, campos, estados e tipos de notificação
│                   (usado pelos outros três módulos, por isso só existe uma vez)
├── client/         ResearcherClient + NotificationListener          → client.jar
├── admin/          AdminClient                                        → admin.jar
└── server/         ResearcherMDB, AdminMDB, BaseMDB, PublicationService,
                    entidades JPA (Publication, PendingPublication, Favorite) → server.jar
```

```
                     serverQueue                        ┌──────────────────────────┐
 Cliente(s)  ─────────────────────────────────────────► │ ResearcherMDB            │
 (utilizador researcher)                                │                          │
                                                        │   PublicationService ──► PostgreSQL
                     adminQueue  🔒 só grupo "admin"    │   (JPA)                  │
 Admin       ─────────────────────────────────────────► │ AdminMDB                 │
 (utilizador admin)                                     └──────────────────────────┘
     ▲  ▲                                                     │            │
     │  └──── respostas (queue temporária de cada nó) ────────┘            │
     └─────── notificationTopic (subscrições duráveis) ◄──────────────────┘
```

---

## 2. Preparar o WildFly (uma vez)

Testado com **WildFly 42.0.0.Final** (`standalone-full.xml`), **JDK 25 ou mais recente** e **PostgreSQL**.

### 2.1 Destinos JMS e segurança

Com o WildFly **desligado**, acrescentar ao `standalone/configuration/standalone-full.xml`, dentro de
`<subsystem xmlns="urn:jboss:domain:messaging-activemq:...">` → `<server name="default">`:

```xml
<!-- logo a seguir ao <security-setting name="#"> que já existe -->
<security-setting name="jms.queue.adminQueue">
    <role name="admin" send="true" consume="true"/>
</security-setting>

<!-- junto das outras <jms-queue> -->
<jms-queue name="serverQueue" entries="java:jboss/exported/jms/queue/serverQueue"/>
<jms-queue name="adminQueue" entries="java:jboss/exported/jms/queue/adminQueue"/>
<jms-topic name="notificationTopic" entries="java:jboss/exported/jms/topic/notificationTopic"/>
```

A regra `#` (que já existe) dá ao grupo `guest` permissão para tudo, incluindo criar subscrições duráveis e
queues temporárias. A regra `jms.queue.adminQueue` é mais específica e substitui-a nessa queue:
**só o grupo `admin` pode enviar para a `adminQueue`**.

### 2.2 Utilizadores de aplicação

Na pasta `bin` do WildFly:

```
add-user.bat -a -u researcher -p Researcher#2026 -g guest
add-user.bat -a -u admin -p Admin#2026 -g guest,admin
```

(em Linux/macOS: `./add-user.sh` com os mesmos argumentos). São os utilizadores que o cliente e o admin usam por
omissão. O `admin` também está no grupo `guest` para poder criar a sua queue temporária de respostas e a sua
subscrição durável.

### 2.3 Base de dados

O servidor usa o datasource **`java:/postgresDS`** (PostgreSQL, base de dados `postgres`), o mesmo do Projeto 2.
As publicações estão no schema `publications_db` (tabelas `publication` e `publication_authors`), preenchidas
pelo `loader` do Projeto 2. As tabelas novas (`pending_publication` e `favorite`) são criadas automaticamente
no arranque (`hibernate.hbm2ddl.auto=update`).

### 2.4 Arrancar

```
cd <WILDFLY>\bin
standalone.bat -c standalone-full.xml
```

No arranque deve aparecer `Deploying ANYCAST queue jms.queue.serverQueue` e `... jms.queue.adminQueue`.

---

## 3. Compilar e instalar o servidor

Sempre a partir da **pasta principal** (o `protocol` tem de ser compilado antes dos outros):

```
mvn clean package
copy server\target\server.jar <WILDFLY>\standalone\deployments\
```

O `server.jar` já leva lá dentro as classes do `protocol`. No WildFly deve aparecer
`Started message driven bean 'ResearcherMDB'`, `'AdminMDB'` e `Deployed "server.jar"`.

---

## 4. Correr

**Cliente (um por investigador, cada um na sua janela):**
```
java -jar client\target\client.jar Carolina
```
Se o nome não for indicado, é pedido ao arrancar.

**Admin:**
```
java -jar admin\target\admin.jar
```

Para usar outro utilizador do WildFly: `java -Djms.user=<user> -Djms.password=<password> -jar ...`.
Se o login for recusado, o programa indica o comando `add-user` a correr.

---

## 5. Funcionalidades

| Nó | Opção | Operação | Queue |
|---|---|---|---|
| Cliente | 1 — listar títulos | `LIST_TITLES` | serverQueue |
| Cliente | 2 — propor publicação (título, autores, ano) | `ADD_PUBLICATION` | serverQueue |
| Cliente | 3 — marcar favorita *(extra)* | `MARK_FAVORITE` | serverQueue |
| Admin | 1 — listar títulos | `LIST_TITLES` | adminQueue |
| Admin | 2 — listar pendentes | `LIST_PENDING` | adminQueue |
| Admin | 3 / 4 — aprovar / rejeitar pendente (`#id`) | `APPROVE_PUBLICATION` / `REJECT_PUBLICATION` | adminQueue |
| Admin | 5 — remover publicação (título) | `REMOVE_PUBLICATION` | adminQueue |
| Admin | 6 — top N favoritas *(extra)* | `TOP_FAVORITES` | adminQueue |

**Notificações** (`notificationTopic`, subscrições **duráveis**, chegam mesmo a quem estava desligado):

| Quando | Tipo (`type`) | Para quem (`target`) |
|---|---|---|
| Proposta aprovada | `APPROVED` | `ALL` — todos os investigadores |
| Proposta rejeitada | `REJECTED` | só o investigador que a propôs |
| Publicação removida | `REMOVED` | `ALL` |
| Nova proposta pendente | `NEW_PENDING` | `ADMIN` — o administrador |

---

## 6. Formato das mensagens

- **Pedido** (cliente/admin → servidor): `MapMessage` com as propriedades `operation` e `researcher`
  (nome de quem envia), os campos no corpo (`title`, `authors`, `year`, `pendingId`, `n`) e
  `JMSReplyTo` = queue temporária do nó que envia.
- **Resposta** (servidor → nó): `TextMessage` enviada para o `JMSReplyTo`, com a propriedade `status`
  (`OK` ou `ERROR`) e `JMSCorrelationID` = `JMSMessageID` do pedido.
- **Notificação** (servidor → tópico): `TextMessage` com as propriedades `type` e `target`.

---

## 7. Requisitos das "Final remarks"

### 7.1 "All incoming messages must have an immediate on-screen print"

| Nó | Mensagens que recebe | O que imprime |
|---|---|---|
| Servidor | todos os pedidos | `[REQUEST RECEIVED] queue=... operation=... from=... id=...` (e `[REPLY SENT]` / `[NOTIFICATION SENT]`) |
| Cliente | respostas e notificações | `[REPLY RECEIVED] status=... correlationId=...` e `[NOTIFICATION RECEIVED] type=... target=...` |
| Admin | respostas e notificações | `[REPLY RECEIVED] ...` e `[NOTIFICATION RECEIVED] type=...` |

No cliente e no admin, **as respostas também são recebidas por um `MessageListener`**, e não por um `receive()`
bloqueante. Assim, até uma resposta que chegue depois dos 10 s de espera é impressa no momento em que chega
(com a indicação `late reply to an earlier request`), e não só no pedido seguinte.

*Teste:* mudar o nome de `server.jar` para `server.jar.off` em `deployments`, fazer um pedido no cliente
(dá "No reply" ao fim de 10 s), voltar a pôr o nome `server.jar` — o pedido, que ficou guardado na queue,
é processado e a resposta aparece logo no cliente.

### 7.2 "You must use JPA if database access is required"

Todo o acesso à base de dados é feito no servidor, pelo `@Stateless PublicationService`, com
`EntityManager` e consultas JPQL sobre as entidades `@Entity` `Publication`, `PendingPublication` e `Favorite`
(unidade de persistência `project3PU`, JTA, `java:/postgresDS`). O cliente e o admin não têm acesso à base de dados.

### 7.3 "Sensible implementation choices"

1. **Duas queues em vez de uma, com segurança no broker.** Os pedidos do admin vão para a `adminQueue`,
   onde o WildFly só deixa enviar utilizadores do grupo `admin`. Quem decide se um pedido é do administrador
   é o broker, com base num utilizador autenticado, e não um campo da mensagem que qualquer cliente podia
   falsificar. Cada MDB só aceita as operações da sua queue (`ResearcherMDB`, `AdminMDB`), e o código comum
   está na classe-mãe `BaseMDB`.
2. **Pedido/resposta com queue temporária e `JMSCorrelationID`.** Cada nó cria uma queue temporária para as
   respostas e verifica que cada resposta corresponde ao pedido atual.
3. **Subscrições duráveis com seletor.** Cada investigador tem uma subscrição durável com
   `target = 'ALL' OR target = '<nome>'`, e o admin uma com `target = 'ADMIN'`. O broker guarda as notificações
   enquanto estão desligados e só lhes entrega as que lhes dizem respeito. O `clientID` (`researcher-<nome>`,
   `admin`) impede que o mesmo investigador, ou dois administradores, estejam ligados ao mesmo tempo.
4. **Propostas pendentes guardadas na base de dados** (tabela `pending_publication`) e não numa queue:
   sobrevivem a reinícios, podem ser listadas e decididas por qualquer ordem.
5. **MDB para as mensagens, `@Stateless` para a base de dados.** Cada operação do `PublicationService` corre
   numa transação própria (`REQUIRES_NEW`). Se falhar, só as alterações dela são desfeitas e o MDB consegue
   na mesma enviar a resposta `ERROR` com a explicação, em vez de a mensagem ser reprocessada.
6. **Notificações só depois de a base de dados ser atualizada.** O `PublicationService` faz commit
   (`REQUIRES_NEW`) e só depois o MDB publica a notificação. Se a gravação falhar, ninguém é notificado.
   Se, pelo contrário, a publicação da notificação falhar depois do commit, a alteração fica feita e
   a falha é só impressa (`[NOTIFICATION FAILED]`), em vez de o pedido ser reprocessado vezes sem conta.
   Num sistema real as duas coisas ficariam numa só transação (XA) ou usar-se-ia o padrão *outbox*
   (guardar a notificação na base de dados na mesma transação e publicá-la depois).
7. **Validação no servidor:** título (máx. 500 caracteres), pelo menos um autor, ano entre 1900 e o ano atual,
   títulos repetidos (comparação sem distinguir maiúsculas), ids inexistentes e campos em falta dão uma
   resposta `ERROR` com uma mensagem clara.
8. **Ao remover uma publicação**, as favoritas que apontam para ela são apagadas primeiro e todos os
   investigadores são avisados.
9. **Se o nó que fez o pedido já fechou** (a queue temporária deixou de existir), o servidor só imprime
   `[NO REPLY]` em vez de falhar, o que faria a mesma mensagem ser processada vezes sem conta.
10. **Um único `Protocol`** (módulo `protocol`) partilhado pelos três nós, para que usem sempre os mesmos nomes.
11. **Leitura do teclado com o charset da consola**, para que títulos com acentos cheguem corretos ao servidor.
12. **Uma só forma do nome do investigador.** O nome é normalizado (sem espaços a mais e em minúsculas)
  no cliente e no servidor, e essa forma é usada no seletor, no `clientID`, na base de dados e no `target`
  das notificações. Assim `Ana` e `ana` são o mesmo investigador, e as notificações guardadas não se perdem
  por o nome ter sido escrito de outra maneira. `ALL` e `ADMIN` são recusados como nomes.

### 7.4 "Identify which points should be built differently in a real system"

**Segurança e identidade**
- Não há autenticação dos investigadores: o nome é escrito por quem arranca o cliente e todos usam o mesmo
  utilizador técnico do WildFly (`researcher`). Num sistema real cada investigador teria a sua conta, e o
  servidor usaria a identidade validada pelo broker (por exemplo `JMSXUserID`) em vez do campo `researcher`.
- Os utilizadores e as palavras-passe por omissão estão no código e a ligação ao WildFly é HTTP sem TLS.
  Num sistema real as credenciais viriam de configuração segura e a ligação seria cifrada.
- Qualquer utilizador do grupo `guest` pode subscrever o tópico com o seletor que quiser e ler as notificações
  de outros. Num sistema real haveria um destino por utilizador, ou permissões por destino.

**Dados**
- As publicações são removidas pelo título e as favoritas são guardadas pelo nome do investigador. Num sistema
  real usar-se-iam identificadores (ids) e uma tabela de utilizadores.
- `hibernate.hbm2ddl.auto=update` cria e altera tabelas no arranque. Num sistema real o esquema seria gerido
  por migrações versionadas (por exemplo Flyway ou Liquibase).
- As listagens devolvem tudo de uma vez, sem paginação.
- As publicações aprovadas ficam sem editora, citações e DOI, porque o cliente só envia título, autores e ano.

**Mensagens**
- As subscrições duráveis nunca são apagadas: um investigador que não volte acumula mensagens no broker para
  sempre. Num sistema real haveria expiração das mensagens e remoção das subscrições.
- Se o cliente fechar antes de a resposta chegar, ela perde-se, porque a queue temporária desaparece. As
  alterações feitas no servidor ficam, mas o cliente não sabe o resultado.
- Os pedidos são feitos por texto livre (títulos) e as respostas e notificações são texto pensado para ser lido
  por pessoas. Num sistema real seriam dados estruturados (por exemplo JSON) e com versões.
- O tempo de espera (10 s), a ligação (`localhost:8080`, em `jndi.properties`) e outros valores estão fixos no
  código. Num sistema real seriam configuráveis.
- Não há tratamento de mensagens que falham repetidamente, além do que o WildFly faz por omissão (a `DLQ`).
- Há um só servidor WildFly e um só broker: não há alta disponibilidade.
- Um investigador só recebe notificações depois de ter ligado pelo menos uma vez, porque é na primeira
  ligação que a sua subscrição durável é criada. Uma aprovação publicada antes disso nunca lhe chega.
  Num sistema real a subscrição (ou uma caixa de notificações na base de dados) seria criada quando o
  investigador fosse registado.

**Interface**
- O cliente e o admin são aplicações de terminal. Num sistema real teriam uma interface web ou gráfica.
