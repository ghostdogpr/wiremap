# Extraction rules

These rules choose between the models that `wiremap check` would accept. The syntax is in [format.md](format.md), and the commands in [cli.md](cli.md).

## Topology

The model describes the product as one deployment, its **topology**: the deployment files that make it up, in order, later files overriding and extending earlier ones (like `docker compose -f a.yaml -f b.yaml`), and the env and config files they read.

- When the user names the topology, use it. Otherwise use the deployment that runs the most of the product: not a test, debug or local-development variant. When the repository's own Makefile, scripts or docs combine files in several ways, take the combination that runs the most product workloads (counted after What to leave out), even when another one is the default.
- Only workloads in the topology become nodes of the repository. A target that only a deployment file outside the topology declares belongs to another topology: make no node and no edge for it, and note it as a judgment call. A neighbour in the same monorepo is the exception: see Monorepos.
- With no deployment file at all, each program the repository builds to run on its own (a `main` entry point, an executable project) is a workload, and its id is the program's name.

Read the topology's files in full before listing nodes: hosts, ports, connection strings, topic names and feature switches are set there.

## Monorepos

When the repository root (the directory that holds `wiremap/`, given to `wiremap` with `--root`) is a subdirectory of a larger git repository, such as one service or one folder of a monorepo:

- The model's own nodes are the workloads whose code or build context is under the root, with the stores and channels they use. Their topology may include deployment files elsewhere in the git repository.
- **Neighbours.** Each other workload of the same git repository that calls a node under the root, publishes to, consumes from, reads or writes one of its channels or stores, or that a node under the root calls, is an outside `service`. Its id is its own workload name, by the Ids rules, as a model of its own directory would write it, so that the models of a monorepo can be joined. Write only its edges to and from the root's nodes: none of its other edges, stores or channels.
- A neighbour's edge into the root is anchored like any edge, at the neighbour's own wiring (the client it creates, the subscription it makes), not at the route that receives it.
- **Paths from the git root.** Anchor a line outside the root (a neighbour's code, shared code, a deployment file, a schema, `CODEOWNERS`) with a path that starts with `/`, relative to the git root: `/libs/db/client.go`, `/CODEOWNERS`. Lines under the root keep paths relative to it.

## Nodes

A node's kind:

- `service`: a workload that runs the product's code, or a product component from an image: an application server, a worker, a feature-flag server, a proxy with logic of its own (see Via). A long-running workload stays a service even when it also runs scheduled work.
- `job`: work a platform runs on a schedule or a trigger, with no long-running workload of its own (see Scheduled tasks).
- `store`: something that keeps data between requests: a database (see Databases), a cache, a search index the product queries, object storage, a shared volume.
- `channel`: a topic, queue, exchange or stream that code publishes to or consumes from by name, unless it is internal to one workload (see Internal queues).
- `external`: a SaaS API, another repository's service, a payment provider, or a stand-in for one.

Fixed rules:

- **One node per workload**: a compose service, a Kubernetes Deployment, StatefulSet, DaemonSet or Job, a Terraform compute or managed-service resource, a serverless function, and each standalone scheduled task (a `job`). Replicas, sidecars of the same workload and init containers are part of it.
- **Databases.** Each database the code names when it connects (the database in a connection string, a DSN, an ORM config) is one store. The server that hosts it is not a node. Schemas and tables are part of their database. A cache or key-value server is one store, unless code selects named databases on it. An embedded in-memory database that production code connects to (H2's `jdbc:h2:mem:`, SQLite's `:memory:`) is a store like any other database.
- **A message broker is not a node.** Each topic, queue or exchange on it is a channel, except an internal one (below). When publishers send to an exchange and each consumer reads from its own queue bound to it, the channel is the exchange the publishers name: the queues are not channels.
- **Internal queues.** A queue or topic that only one workload both publishes to and consumes from is internal to it: no channel. This covers job queues whose producer and worker are the same workload (BullMQ, Sidekiq, Celery and the like) and pub/sub a workload uses to sync its own replicas (a socket.io adapter). The broker it runs on is then a store of that workload, its id by the store rules (the compose service), with one `write` edge carrying the data of those messages. A queue or topic that another workload, a neighbour or an outside node publishes to or consumes from stays a channel.
- **A shared volume is a store** when two or more nodes mount the same named volume or host directory and at least one of them writes to it at runtime. A mount that one node uses alone, or that every node only reads (configuration), is part of the node.
- **Stand-ins.** A third-party image in the topology that stands in for an outside system the product only uses as a client (a fake SMTP server such as MailDev, a cloud or S3 emulator, a payment mock) is an `external`, not a `service`, and is kept, not left out as a test.
- **Scheduled tasks.** A scheduled task that is part of a service's code or deployment (a timer or cron library in its code, a cron entry in its image, a schedule that runs its own entry point) belongs to that service: no node of its own, and its edges are the service's. A standalone one, deployed on its own (a cloud scheduled query, a Dataflow or Cloud Scheduler job, a Kubernetes CronJob with its own image, a pipeline a trigger starts), is a `job`. Its id is the task's own name as configured (the CronJob's `metadata.name`, the scheduled query's display name, the scheduler job's name), never the name of what it reads, writes or calls. Its own anchor is the line that defines it: the CronJob's `name:`, the resource header or name of the scheduled query or scheduler job.
- **Outside nodes.** A node that no deployment file in the repository declares is marked `outside`. Its kind follows from how the product reaches it: `store` when it is read or written, `channel` when it is published to or consumed from, `external` otherwise. A neighbour in the same monorepo is a `service` (see Monorepos).
- **Actors.** Write the actor `user` when the topology exposes an entry point for end users, and `operator` when it exposes an interface that changes the product's behaviour (feature flags, settings, content management). Write no other actor. An entry point is **exposed** when the deployment publishes it on a fixed host port (`"8080:8080"`), an ingress, a LoadBalancer or NodePort service, or a cloud load balancer or API gateway. A container port with no fixed host port (`"8080"`) is not exposed.
- **Client code is the actor.** Code that runs on the user's device (a browser bundle a node serves, a mobile app) is part of `user`, and its requests are edges from `user`. A request it makes programmatically (fetch, XHR, an SDK call) is an edge whatever host it goes to. Static assets it loads from hosts the topology doesn't declare (stylesheets, fonts, images, scripts from a CDN) are not edges. A client app that no node serves (a mobile app shipped through a store) is left out with its edges.

## What to leave out

The model describes the product's behaviour in production. Leave out these workloads, with every edge to or from them:

- **Tests**: test runners, integration and end-to-end suites, mock and stub servers, fixtures, anything in a test directory or a test-only deployment file.
- **Traffic generation**: load generators, traffic simulators, synthetic users, scripts that drive the product.
- **CI and build**: CI workflows, build-only containers, code generators, release tooling.
- **Dev tooling**: local-development-only workloads, database admin UIs, documentation sites.
- **Observability**: workloads that collect, process, store, query or display telemetry (traces, metrics, logs, profiles): collectors, agents, tracing backends, metric and log stores, dashboards, telemetry control planes. Leave out every edge whose only purpose is telemetry (OTLP export, scraping, log shipping, profiling, remote configuration of instrumentation such as OpAMP), even between kept nodes.

A proxy route to a left-out workload is left out with it. When a kept node queries a telemetry backend for a product feature (it shows the data to users or decides something with it), keep that backend as a `store` and that `read` edge; the export edges into it still stay out.

Feature-flag services and their evaluations, authentication, configuration services, proxies and gateways that product traffic goes through, scheduled tasks and migrations deployed as workloads are product behaviour: keep them. When a workload doesn't clearly fall on one side, keep it and record a judgment call.

## Ids

- **A workload**: the name it is declared under. Compose: the service key, not `container_name` or `hostname`. Kubernetes: the workload's `metadata.name`. Terraform: the resource's `name` argument when it is a literal, else its label. Helm: the rendered name when the chart writes it literally, else the chart name.
- **A store**: the database name exactly as configured, case kept (`WorkshopManagementEventStore`). When it has none (Redis, a cache, a key-value store), the name the repository gives that connection: the compose or Kubernetes service when there is one, otherwise the config section or client the code wires it through. Never a host or an address, which change per environment.
- **A shared volume**: the named volume's name, or for a host directory its path relative to the repository root.
- **A channel**: the topic, queue or exchange name exactly as configured, case kept.
- **An external**: the host name it is reached on (`api.example.com`), lowercase, without scheme, port or path. When the repository only uses a vendor SDK with its default host, the vendor's documented API host. When the host is a setting with no value anywhere in the repository, the setting's key, lowercase, with `_` as `-` (`PAYMENT_GATEWAY_URL` gives `payment-gateway-url`). A default or value whose host is a loopback or unspecified address (`localhost`, `127.0.0.1`, `::1`, `0.0.0.0`) counts as no value: `PERSISTOR_URL` defaulting to `http://localhost:8001` gives `persistor-url`. Only the id changes: the line that sets the loopback value still serves as the edge's target anchor. When the setting is a config path rather than a flat env var, its key is its segments joined with `-`, in lowercase kebab-case (`notifications.smtp.transport.host` gives `notifications-smtp-transport-host`, `oauth.issuerUrl` gives `oauth-issuer-url`), so that it never reads like a host. A stand-in's id is its workload id.
- **A host from runtime data.** A host that comes from data at runtime, whether stored (federation peers, webhook URLs, push endpoints, user-registered providers) or taken from a response and never stored (a URL another API returns), gives one external per kind, not one per host. Its id is the code's own name for the field that holds the URL or host, after the name of what holds it, in kebab-case, with a word that ends the one and starts the other written once: a webhook's `url` gives `webhook-url`, an SSO domain's `domain` gives `sso-domain`, a profile's `pictureUrl` gives `profile-picture-url`. When the repository uses one protocol for all such peers, the id is the protocol's own word for them (`fediverse`).
- **A host that differs per environment.** When the repository sets a host to different values for different environments (in env files, overlays or values files), first remove the environment words from each host: `staging`, `stage`, `stg`, `prod`, `production`, `dev`, `test`, `qa` and `sandbox`, as a whole label or as a part of one joined by `-` or `.` (`pay-staging.api.example.com` becomes `pay.api.example.com`). When the hosts are then equal, the id is that host (`ledger.staging.example.com` and `ledger.example.com` give `ledger.example.com`). Otherwise it is the part they share: their labels from the left, up to the first label that differs (`search.example.com` and `search.internal` give `search`). When that part is empty or only a generic word (`api`, `www`, `app`), take the setting's key, as for a host with no value. Never pick one environment's host.
- An id keeps the characters node ids allow: cut a configured name at the first character they don't (`assignments:{role}` gives `assignments`).
- Write each id as the repository spells it: no role names of your own (`main-db`, `events`), no added prefix or suffix, except when ids clash.
- **Clashing ids.** When two nodes would get the same id, the first of them in this order keeps it: actor, service, job, store, channel, external. Each other one adds the suffix of its kind: a service `-service`, a job `-job`, a store `-db`, a channel `-topic` (`-queue` when the repository calls it a queue), an external `-api`. A service `billing` with a database `billing` and a topic `billing` gives `billing`, `billing-db` and `billing-topic`; the actor `user` with a topic `user` gives `user` and `user-topic`. Never make an id from a path (`databases/billing`).

## Display names

Write `as <Name>` on a node only when its id runs words together with no separator or capital, such as `workshopmanagementeventhandler` or `customermanagementapi`. Ids like `orders-db`, `fraud_check` or `GuildApp` get none.

- Take the name from the repository's own spelling of the same workload when one marks each word with a capital, such as a project, module, package or class name (`cartservice.csproj` and `Featureflagservice` don't): `WorkshopManagementEventHandler.csproj` gives `WorkshopManagementEventHandler`, keeping its acronyms and exact casing, like `CustomerManagementAPI`.
- Otherwise recase the id, one capital per word: `mailserver` gives `MailServer`.

## Engines and languages

Write `on <word>` on every service, job, store and channel whose engine or language the repository shows.

- For a store or a channel, the engine it runs on. For a service or a job, the language of its entry point (the file the build or image runs): never a framework (`aspnet`, `spring`, `nextjs`, `zio`). A scheduled query is `sql`, anchored at the line that holds its query or names its query file.
- On an outside or planned node, write it when the repository names the engine (a client library, a connection string).

Its tech anchor is one line, from the first of these that exists:

1. For a store or a channel: the image line in the compose or Kubernetes file (`image: postgres:16`), or the `FROM` line of the Dockerfile that builds it; else the connection string's scheme (`postgres://…`, `redis://…`); else the client library the code connects with (`RabbitMQ.Client`, `go-redis`, `"pg"`).
2. For a service or a job: the build file that builds it (`build.sbt` or its `scalaVersion` line, `go.mod | go 1.22`, the `.csproj` `<Project Sdk=…>` line, `package.json`, with `"typescript"` making it `typescript`, `Cargo.toml`, `pom.xml` or `build.gradle`, `mix.exs`, `composer.json`); else the Dockerfile's base image (`FROM python:3.10`).

Spellings:

- Languages: `csharp`, `go`, `java`, `kotlin`, `scala`, `python`, `typescript`, `javascript`, `ruby`, `php`, `rust`, `cpp`, `c`, `elixir`, `swift`, `fsharp`, and `sql` for a scheduled query. TypeScript is `typescript` even when compiled to JavaScript.
- Stores: `postgres` (not `postgresql`), `mysql`, `mariadb`, `sqlserver` (not `mssql`), `oracle`, `sqlite`, `mongodb`, `redis`, `valkey`, `memcached`, `cassandra`, `dynamodb`, `elasticsearch`, `opensearch`, `s3` (and S3-compatible: `minio`), `eventstoredb`.
- Channels: `kafka`, `rabbitmq`, `nats`, `pubsub` (Google Pub/Sub), `sqs`, `sns`, `kinesis`, `eventhubs`, `servicebus`, and `redis` for Redis pub/sub or streams.
- A broker kept as a store for internal queues takes its store word when there is one (`valkey`, `redis`), else its channel word (`rabbitmq`).
- A managed variant takes its engine's word: Aurora Postgres and Cloud SQL Postgres are `postgres`.

## Edges

An edge holds no endpoints, methods, routes, tables or buckets.

- A `call` is a request (HTTP, gRPC, GraphQL, RPC, an SDK call). The response is part of the same edge, never a reverse edge.
- A `write` to a store covers the node's reads of it too. An operation that reads and writes atomically (upsert, increment, compare-and-set, `INSERT … RETURNING`) changes the store; a statement that changes no rows or keys (a lock in a rolled-back transaction, an `EXPLAIN`) doesn't.

Fixed rules:

- **One edge per source, kind and target**, carrying all the data between them.
- **Code counts if it ships.** An edge exists when non-test code built into the node's deployed artifact makes it, including code behind a feature flag or a configuration switch, whatever the switch's value in this topology, except as the next two rules say. Leave out only code that is clearly unused (no caller anywhere in the node). A client that is created but never called makes no edge.
- **Exclusive backends.** When a setting picks one of several mutually exclusive backends for the same role (a storage driver choosing S3, Swift, Azure or local disk; a mailer adapter), only the backend that the topology's configuration selects is an edge, or the setting's default when the topology leaves it unset. When the setting has no default and the topology configures no backend, keep the first backend the code tries, so the feature stays visible. A backend chosen at build time (a build flavour, a compile-time switch) counts as chosen by the topology's configuration. Note the others as a judgment call. A feature flag or an optional feature that adds a target beside the others is not such a switch.
- **One artifact, several workloads.** When two or more workloads run the same image or artifact with different commands (a web server and a job worker), each one's edges come from the code its own entry point reaches, not from everything in the artifact.
- **Library and framework wiring counts**: a framework that reads a store, a listener annotation that consumes a topic, an infrastructure resource that pushes events to a service. Each makes an edge from the node whose code or configuration sets it up.
- **Not edges**: `depends_on`, links, network membership, DNS, service discovery, health checks, readiness and liveness probes, build-time dependencies, image pulls, a store's own init scripts.
- **Setup-only connections** make no store and no edge: a connection whose only purpose is creating, migrating or checking a database, such as connecting to SQL Server's `master` to run `CREATE DATABASE`.
- **Placeholder addresses.** A host that is a single label (no dot), that no deployment file declares and no configuration sets, is a placeholder (fault injection, examples, deliberately unreachable targets): no node, no edge, and a judgment call. A loopback or unspecified host that a setting defaults to is not a placeholder: the setting counts as having no value (see Ids).
- **Test and in-process adapters** reach nothing: a mailer that keeps messages in memory, a stub transport, an in-memory storage layer of the code's own (a map in a test adapter) make no edge. An embedded in-memory database that production code connects to is not one of them: it is a store (see Databases).
- **Self calls.** Write a `call` from a service to itself only when replicas of that workload call each other in code: a client the workload builds to reach other instances of itself, such as pods forwarding a message to the pod that owns a shard, cluster membership or gossip. Write none for a health check that pings instances, for a call that stays inside one process (an in-memory handler, a local actor, a function call), or for a call that reaches another instance only through a load balancer the code doesn't address.
- **Edges from actors** go to the node that handles the request, through `via` (below). **Edges from outside nodes** (webhooks, callbacks) go to the node that receives them, anchored at the route that receives them.

## Via

A proxy, gateway, ingress, mesh or load balancer that only forwards requests is not a node: write `via <its workload id>` on each edge that goes through it, and point the edge at the final target its routes resolve to, even when the caller's configuration names the proxy's address. Forwarding includes routing, redirects, retries, timeouts, TLS, header rewriting, rate limits, and filters that only delay or fail requests for testing, all set in the proxy's configuration.

A proxy with logic of its own (it transforms, aggregates, authorizes or answers requests, in code or in scripts or plugins in its configuration) is a `service`: its callers `call` it and it `call`s its targets, anchored at its routes.

## Data

Data entries are broad topics, never fields.

- **One entry per business entity.** Name an entry after the entity a message, table or payload is about, not after the message: strip verbs and the suffixes `Request`, `Response`, `Reply`, `Result`, `Event`, `Message`, `Dto`, `Model`, `Record`, `Entity`, `List`, again until none is left (`AssetResponseDto` gives `asset`, `ClusterGroupRequestResponseDto` gives `cluster-group`). `CreateInvoiceRequest`, `InvoiceResult` and the `invoices` table are all `invoice`. Strip a leading verb only when a noun follows it (`GetRate` gives `rate`); keep a one-word name as it is, even when it reads as a verb (`RefundRequest` gives `refund`). Also drop the words that only select a part of the entity (`Supported`, `Available`, `Active`, `Recent`, `Current`, `All`): `GetSupportedCurrenciesResponse` gives `currency`.
- **Id form**: singular, English (`exchange-rate`, `user-session`).
- **Nested types belong to their parent.** A type that only appears inside another (`BasketLine` inside `Basket`) is not an entry, and a message that carries it carries the parent's entry: `AddItemRequest` holding a `BasketLine` carries `basket`. A type that also travels on its own as a top-level message carrying data is an entry.
- **Child tables belong to their parent.** A table or type that exists only for a parent entity folds into the parent's entry. It folds only into a parent it references (a foreign key, the parent's id in its key, a field that holds it): a lookup table that the parent references, such as `user_roles` referenced by `users`, is not a child of it. It is a child when its name is the parent's name followed by a thing of it (`account_pins`, `accounts_tags`, `AccountNote`), or when its rows hang off the parent's rows (each row references one parent row, and no table but its own children references it), such as a pin, stat, mute, note, alias or tag table of the parent. A join table folds into the first of the tables it joins that its name names; a join table whose name names neither (`bookmarks`, `mentions`) is its own entry. Fold again until the parent is not itself a child: `account_aliases`, `account_pins`, `account_stats` and `accounts_tags` are all `account`. It is its own entry only when it travels on its own: as what an API route returns or takes (JSON or REST, gRPC, GraphQL, ActivityPub and similar machine interfaces, never HTML, server-rendered or admin pages) or as a top-level message. So a schema of a hundred tables gives a few dozen entries, one per entity the product exposes or stores on its own.
- **Wrapping messages.** A message that only wraps another entry's type, with nothing beside it but identifiers, carries that entry: `AddItemRequest { user_id, item }` carries `basket`. A message that adds descriptive or personal fields of its own is its own entry, named by the rule above: `SendReceiptRequest { email, order }` is `receipt`, and `pii` for its email.
- **Acknowledgements.** A bare acknowledgement or an empty message carries nothing; every other message carries the entry it is about.
- **Each edge lists what it moves** in both directions: request and response, message, stored rows. It lists it for every operation the node calls on that target (each RPC method, each route, each statement), not only the first one found.
- **Credentials that only authenticate a call** (a bearer token or session cookie in a header, an API key) are not data of that call. The call that issues or exchanges them (a login, a token endpoint, an OAuth callback) carries them.
- **Schema**: `schema <path>` points only to a file that exists to define the data. Code classes, ORM models and SQL strings in code are not schemas. Add `#<Name>` when exactly one top-level type or table in that file is named after the entity once the suffixes above are stripped until none is left, and only the suffixes: `InvoiceResult` and `InvoiceResponseDto` name `invoice`, `GetInvoiceRequest` names `get-invoice`. A plural table name counts as its singular: `#accounts` names `account`. With two or more, or none, write the file alone. One schema per entry, an IDL over DDL; with no such file, no schema.
- **Sensitivity**: `secret` for credentials, tokens or keys, `payment` for card or bank details, `pii` for personal data (name, email, address, phone, IP address). Look at every field the entity holds, its nested types included. Use the highest that applies, in that order; none otherwise.
- **Derived**: write `from <ids>` only when the repository states the derivation in words (schema documentation, a comment on the type or handler saying B is built from A).
- **Product data only.** Telemetry and health status are not data. Feature-flag definitions are not data, except that a feature-flag evaluation edge carries `feature-flag`.

## Groups

Make groups only from these sources:

- **Namespaces**: a Kubernetes namespace, when the topology uses more than one. Id: the namespace.
- **Grouping declarations**: compose `profiles`, a Helm release, a Terraform module instance, and a label or annotation that names an owner or a domain (`team`, `owner`, `app.kubernetes.io/part-of`). Id: the declared value.
- **CODEOWNERS**: one group per owner that is a team, holding the nodes whose build context it owns. Id: the team's name after its last `/`. In a monorepo, look for it at the git root too (`/CODEOWNERS`, `/.github/CODEOWNERS`).
- **Folder layout**: a directory that holds the build contexts of at least two nodes but not of every node with code. Id: the directory's name.
- **Documentation**: a doc in the repository that names an owner or a domain (a team, a bounded context) and states its members, as a list or per node. A node is stated in the group when its own entry, row or sentence in the doc names the group, whatever the wording (`part of`, `in`, `owned by`, `for the Workshop Management context`). The group holds every node stated to be in it, plus a database the doc says one of them owns. A doc that names a group but states no node in it makes no group. Id: the name as written, in lowercase kebab-case.

Every group also holds the stores and channels that its members' own deployment files declare (their Terraform, manifests or compose services), in addition to the members its source gives, each with a member anchor at the line that declares it, unless a group inside it already holds that node.

A source that holds every node of the model makes no group (a single source root, a catch-all CODEOWNERS entry, a label every workload carries). A technical layer or tier (frontend, backend, database, infrastructure, tools, a diagram package) is never a group. A group is inside another when every node of the first is in the second and both come from the same source (nested folders, a namespace and a sub-namespace).

## Anchors

An `at` anchor's snippet is one line of its file, copied verbatim without its leading and trailing spaces. When the line is longer than 120 characters, take a contiguous part of it of at least 20 characters that holds what identifies the fact. Prefer a line that appears once in the file. Follow variable indirection to the line that holds the literal value (`LEDGER_ADDR=ledger:${LEDGER_PORT}` in an env file, not `LEDGER_ADDR` in the compose file). Anchor only into the repository's own files: never vendored, generated or dependency code (`node_modules`, `vendor`, generated stubs).

- **A node's own anchor** is one line, its declaration: the compose service key (`cart:`), the workload's `name:` in its manifest, the Terraform resource header. For a database: the line that names the database in the connection configuration in effect for this topology, deployment configuration over a default in code, taken from the first connecting node in id order. For a channel: its declaration in infrastructure (a topic resource, a creation script) when there is one, else the deployment configuration line that holds its name, else the code constant that holds it. For a shared volume: the volume's declaration, or for a host directory its first mount line in topology order. For a program with no deployment file: the line that declares its entry point.
- **An edge's anchors** are one or two:
  1. The **existence anchor**: the line whose removal would remove the edge. Prefer, in this order: the line that creates the client, connection or subscription for this target (`NewLedgerClient(conn)`, `AddDbContext`, a listener annotation, a proxy route, a subscription resource), and when the code creates a channel or connection, then a client on it, then subscribes it, the line that creates the client the code calls through (the stub, not its channel; the consumer, not its `subscribe` call); when the node does that through its own helpers, the outermost line, the wiring call in the node's code that hands this target's address or configuration over, not a line inside the helper; between candidates, a line only this target uses; else the first call site in the file with the most call sites for this edge, the first such file by path when tied. For an actor's edge to a node of the topology, never client code: the proxy route that sends to the target when the edge goes `via` a proxy, else the ingress rule or the fixed host port. For an actor's edge to an external or an outside node (the browser calling a third-party host directly: map tiles, a licensing API, a presigned upload to object storage), the line that holds the literal host or URL the client code uses; when the host is built at runtime, the server line that hands it to the client; when the host lives only in a vendor SDK's code, the line that loads or configures the SDK.
  2. The **target anchor**, unless the existence anchor's line already holds the literal address the connection uses (host, URL, database, topic or queue name): the line where that address or name literally appears (for a database, the line that names the database; for a channel, the topic or queue name), as in effect for this topology, deployment configuration over a default in code. A logical name that configuration maps to an address doesn't count, even when it equals the target's id. For an edge through a `via`, the proxy route line that names the target; for an actor's edge to a node of the topology, whose existence anchor is already the route, the line that holds the literal address the proxy forwards to.
- **A group's anchors**: a group stated as a whole (a namespace declaration, a CODEOWNERS line, a profile, a Helm release) has one own anchor, the line that states it; a folder group's is the build-context line of its first member in id order. A group stated per node (a label on each workload, a doc line per node) has instead one member anchor per member: the line that states that node is in it. Either way, a store or a channel that a group holds through its members' deployment files has a member anchor at the line that declares it.

## Planned

Write a `planned` node or edge only when the user describes a change that is not built yet.

- **A proposal** ("Propose adding a notifications service that consumes order-placed") is edited into the model as Update edits it, with the working `wiremap/` copied to a temporary directory before any edit as its base. Write what the change adds, planned, and touch nothing else: ids, names and data by the rules above, from the user's words; a tech only when the user names it, and a group only when the user names one the model has (a group of planned members alone has no anchor); an existing node it reaches as it is, or a new outside node when the user names one. When the repository has no `wiremap/`, extract it first. Run `wiremap fmt` and `wiremap check`, and fix what check reports except a rule problem; then end with `wiremap report --base <tmp>` and its output. A planned edge that breaks a rule is a rule problem: report it.
- A proposal only adds. When the user asks to propose a removal, or a change to a built node or edge (its data, `via` or tech), say that the model can't mark one, and change nothing.
- **When the code builds a planned node or edge**, Update makes it built: it drops `planned` and adds the anchors the rules above give, a node's tech with its tech anchors and its member anchors included, keeping the planned item's id, name and data unless the code makes them otherwise. A planned item the change doesn't build stays as it is.
