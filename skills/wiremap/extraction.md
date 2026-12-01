# Extraction rules

These rules choose between the models that `wiremap check` would accept. The syntax is in [format.md](format.md), and the commands in [cli.md](cli.md).

## Topology

The model describes the product as one deployment, its **topology**: the deployment files that make it up, in order, later files overriding and extending earlier ones (like `docker compose -f a.yaml -f b.yaml`), and the env and config files they read.

- When the user names the topology, use it. Otherwise use the deployment that runs the most of the product: not a test, debug or local-development variant. When the repository's own Makefile, scripts or docs combine files in several ways, take the combination that runs the most product workloads (counted after What to leave out), even when another one is the default.
- Only workloads in the topology become nodes of the repository. A target that only a deployment file outside the topology declares belongs to another topology: make no node and no edge for it, and note it as a judgment call.
- With no deployment file at all, each program the repository builds to run on its own (a `main` entry point, an executable project) is a workload, and its id is the program's name.

Read the topology's files in full before listing nodes: hosts, ports, connection strings, topic names and feature switches are set there.

## Nodes

A node's kind:

- `service`: a workload that runs the product's code, or a product component from an image: an application server, a worker, a scheduled job, a feature-flag server, a proxy with logic of its own (see Via).
- `store`: something that keeps data between requests: a database (see Databases), a cache, a search index the product queries, object storage, a shared volume.
- `channel`: a topic, queue, exchange or stream that code publishes to or consumes from by name.
- `external`: a SaaS API, another repository's service, a payment provider, or a stand-in for one.

Fixed rules:

- **One node per workload**: a compose service, a Kubernetes Deployment, StatefulSet, DaemonSet, Job or CronJob, a Terraform compute or managed-service resource, a serverless function. Replicas, sidecars of the same workload and init containers are part of it.
- **Databases.** Each database the code names when it connects (the database in a connection string, a DSN, an ORM config) is one store. The server that hosts it is not a node. Schemas and tables are part of their database. A cache or key-value server is one store, unless code selects named databases on it.
- **A message broker is not a node.** Each topic, queue or exchange on it is a channel. When publishers send to an exchange and each consumer reads from its own queue bound to it, the channel is the exchange the publishers name: the queues are not channels.
- **A shared volume is a store** when two or more nodes mount the same named volume or host directory and at least one of them writes to it at runtime. A mount that one node uses alone, or that every node only reads (configuration), is part of the node.
- **Stand-ins.** A third-party image in the topology that stands in for an outside system the product only uses as a client (a fake SMTP server such as MailDev, a cloud or S3 emulator, a payment mock) is an `external`, not a `service`, and is kept, not left out as a test.
- **Outside nodes.** A node that no deployment file in the repository declares is marked `outside`. Its kind follows from how the product reaches it: `store` when it is read or written, `channel` when it is published to or consumed from, `external` otherwise.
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

Feature-flag services and their evaluations, authentication, configuration services, proxies and gateways that product traffic goes through, scheduled jobs and migrations deployed as workloads are product behaviour: keep them. When a workload doesn't clearly fall on one side, keep it and record a judgment call.

## Ids

- **A workload**: the name it is declared under. Compose: the service key, not `container_name` or `hostname`. Kubernetes: the workload's `metadata.name`. Terraform: the resource's `name` argument when it is a literal, else its label. Helm: the rendered name when the chart writes it literally, else the chart name.
- **A store**: the database name exactly as configured, case kept (`WorkshopManagementEventStore`). When it has none (Redis, a cache, a key-value store), the name the repository gives that connection: the compose or Kubernetes service when there is one, otherwise the config section or client the code wires it through. Never a host or an address, which change per environment.
- **A shared volume**: the named volume's name, or for a host directory its path relative to the repository root.
- **A channel**: the topic, queue or exchange name exactly as configured, case kept.
- **An external**: the host name it is reached on (`api.example.com`), lowercase, without scheme, port or path. When the repository only uses a vendor SDK with its default host, the vendor's documented API host. When the host is a setting with no value anywhere in the repository, the setting's key, lowercase, with `_` as `-` (`PAYMENT_GATEWAY_URL` gives `payment-gateway-url`). A stand-in's id is its workload id.
- An id keeps the characters node ids allow: cut a configured name at the first character they don't (`assignments:{role}` gives `assignments`).
- Write each id as the repository spells it: no role names of your own (`main-db`, `events`), no added prefix or suffix.

## Display names

Write `as <Name>` on a node only when its id runs words together with no separator or capital, such as `workshopmanagementeventhandler` or `customermanagementapi`. Ids like `orders-db`, `fraud_check` or `GuildApp` get none.

- Take the name from the repository's own spelling of the same workload when one marks each word with a capital, such as a project, module, package or class name (`cartservice.csproj` and `Featureflagservice` don't): `WorkshopManagementEventHandler.csproj` gives `WorkshopManagementEventHandler`, keeping its acronyms and exact casing, like `CustomerManagementAPI`.
- Otherwise recase the id, one capital per word: `mailserver` gives `MailServer`.

## Engines and languages

Write `on <word>` on every service, store and channel whose engine or language the repository shows.

- For a store or a channel, the engine it runs on. For a service, the language of its entry point (the file the build or image runs): never a framework (`aspnet`, `spring`, `nextjs`, `zio`).
- On an outside or planned node, write it when the repository names the engine (a client library, a connection string).

Its tech anchor is one line, from the first of these that exists:

1. For a store or a channel: the image line in the compose or Kubernetes file (`image: postgres:16`), or the `FROM` line of the Dockerfile that builds it; else the connection string's scheme (`postgres://…`, `redis://…`); else the client library the code connects with (`RabbitMQ.Client`, `go-redis`, `"pg"`).
2. For a service: the build file that builds it (`build.sbt` or its `scalaVersion` line, `go.mod | go 1.22`, the `.csproj` `<Project Sdk=…>` line, `package.json`, with `"typescript"` making it `typescript`, `Cargo.toml`, `pom.xml` or `build.gradle`, `mix.exs`, `composer.json`); else the Dockerfile's base image (`FROM python:3.10`).

Spellings:

- Languages: `csharp`, `go`, `java`, `kotlin`, `scala`, `python`, `typescript`, `javascript`, `ruby`, `php`, `rust`, `cpp`, `c`, `elixir`, `swift`, `fsharp`. TypeScript is `typescript` even when compiled to JavaScript.
- Stores: `postgres` (not `postgresql`), `mysql`, `mariadb`, `sqlserver` (not `mssql`), `oracle`, `sqlite`, `mongodb`, `redis`, `valkey`, `memcached`, `cassandra`, `dynamodb`, `elasticsearch`, `opensearch`, `s3` (and S3-compatible: `minio`), `eventstoredb`.
- Channels: `kafka`, `rabbitmq`, `nats`, `pubsub` (Google Pub/Sub), `sqs`, `sns`, `kinesis`, `eventhubs`, `servicebus`, and `redis` for Redis pub/sub or streams.
- A managed variant takes its engine's word: Aurora Postgres and Cloud SQL Postgres are `postgres`.

## Edges

An edge holds no endpoints, methods, routes, tables or buckets.

- A `call` is a request (HTTP, gRPC, GraphQL, RPC, an SDK call). The response is part of the same edge, never a reverse edge.
- A `write` to a store covers the node's reads of it too. An operation that reads and writes atomically (upsert, increment, compare-and-set, `INSERT … RETURNING`) changes the store; a statement that changes no rows or keys (a lock in a rolled-back transaction, an `EXPLAIN`) doesn't.

Fixed rules:

- **One edge per source, kind and target**, carrying all the data between them.
- **Code counts if it ships.** An edge exists when non-test code built into the node's deployed artifact makes it, including code behind a feature flag or a configuration switch, whatever the switch's value in this topology. Leave out only code that is clearly unused (no caller anywhere in the node). A client that is created but never called makes no edge.
- **Library and framework wiring counts**: a framework that reads a store, a listener annotation that consumes a topic, an infrastructure resource that pushes events to a service. Each makes an edge from the node whose code or configuration sets it up.
- **Not edges**: `depends_on`, links, network membership, DNS, service discovery, health checks, readiness and liveness probes, build-time dependencies, image pulls, a store's own init scripts.
- **Setup-only connections** make no store and no edge: a connection whose only purpose is creating, migrating or checking a database, such as connecting to SQL Server's `master` to run `CREATE DATABASE`.
- **Placeholder addresses.** A host that is a single label (no dot), that no deployment file declares and no configuration sets, is a placeholder (fault injection, examples, deliberately unreachable targets): no node, no edge, and a judgment call.
- **Test and in-process adapters** reach nothing: a mailer that keeps messages in memory, a stub transport, an in-memory storage layer make no edge.
- **Self calls.** Write a `call` from a service to itself only when replicas of that workload call each other in code: a client the workload builds to reach other instances of itself, such as pods forwarding a message to the pod that owns a shard, cluster membership or gossip. Write none for a health check that pings instances, for a call that stays inside one process (an in-memory handler, a local actor, a function call), or for a call that reaches another instance only through a load balancer the code doesn't address.
- **Edges from actors** go to the node that handles the request, through `via` (below). **Edges from outside nodes** (webhooks, callbacks) go to the node that receives them, anchored at the route that receives them.

## Via

A proxy, gateway, ingress, mesh or load balancer that only forwards requests is not a node: write `via <its workload id>` on each edge that goes through it, and point the edge at the final target its routes resolve to, even when the caller's configuration names the proxy's address. Forwarding includes routing, redirects, retries, timeouts, TLS, header rewriting, rate limits, and filters that only delay or fail requests for testing, all set in the proxy's configuration.

A proxy with logic of its own (it transforms, aggregates, authorizes or answers requests, in code or in scripts or plugins in its configuration) is a `service`: its callers `call` it and it `call`s its targets, anchored at its routes.

## Data

Data entries are broad topics, never fields.

- **One entry per business entity.** Name an entry after the entity a message, table or payload is about, not after the message: strip verbs and the suffixes `Request`, `Response`, `Reply`, `Result`, `Event`, `Message`, `Dto`, `Model`, `Record`, `Entity`, `List`. `CreateInvoiceRequest`, `InvoiceResult` and the `invoices` table are all `invoice`. Strip a leading verb only when a noun follows it (`GetRate` gives `rate`); keep a one-word name as it is, even when it reads as a verb (`RefundRequest` gives `refund`).
- **Id form**: singular, English (`exchange-rate`, `user-session`).
- **Nested types belong to their parent.** A type that only appears inside another (`BasketLine` inside `Basket`) is not an entry, and a message that carries it carries the parent's entry: `AddItemRequest` holding a `BasketLine` carries `basket`. A type that also travels on its own as a top-level message carrying data is an entry.
- **Wrapping messages.** A message that only wraps another entry's type, with nothing beside it but identifiers, carries that entry: `AddItemRequest { user_id, item }` carries `basket`. A message that adds descriptive or personal fields of its own is its own entry, named by the rule above: `SendReceiptRequest { email, order }` is `receipt`, and `pii` for its email.
- **Scalars aren't data.** Look at the top-level request or response message only, never a nested type. A message whose fields are all identifiers, codes, amounts, counts, dates, flags or lists of these carries no data, unless the call returns or changes the entity those ids refer to; a bare acknowledgement carries nothing. A message with descriptive or personal fields (names, descriptions, emails, addresses) or with a nested message is data. An edge may carry no data.
- **Each edge lists what it moves** in both directions: request and response, message, stored rows.
- **Credentials that only authenticate a call** (a bearer token or session cookie in a header, an API key) are not data of that call. The call that issues or exchanges them (a login, a token endpoint, an OAuth callback) carries them.
- **Schema**: `schema <path>` points only to a file that exists to define the data. Code classes, ORM models and SQL strings in code are not schemas. Add `#<Name>` when exactly one top-level type or table in that file is named after the entity once the suffixes above are stripped, and only the suffixes: `InvoiceResult` names `invoice`, `GetInvoiceRequest` names `get-invoice`. With two or more, or none, write the file alone. One schema per entry, an IDL over DDL; with no such file, no schema.
- **Sensitivity**: `secret` for credentials, tokens or keys, `payment` for card or bank details, `pii` for personal data (name, email, address, phone, IP address). Look at every field the entity holds, its nested types included. Use the highest that applies, in that order; none otherwise.
- **Derived**: write `from <ids>` only when the repository states the derivation in words (schema documentation, a comment on the type or handler saying B is built from A).
- **Product data only.** Telemetry and health status are not data. Feature-flag definitions are not data, except that a feature-flag evaluation edge carries `feature-flag`.

## Groups

Make groups only from these sources:

- **Namespaces**: a Kubernetes namespace, when the topology uses more than one. Id: the namespace.
- **Grouping declarations**: compose `profiles`, a Helm release, a Terraform module instance, and a label or annotation that names an owner or a domain (`team`, `owner`, `app.kubernetes.io/part-of`). Id: the declared value.
- **CODEOWNERS**: one group per owner that is a team, holding the nodes whose build context it owns. Id: the team's name after its last `/`.
- **Folder layout**: a directory that holds the build contexts of at least two nodes but not of every node with code. Id: the directory's name.
- **Documentation**: a doc in the repository that names an owner or a domain (a team, a bounded context) and states its members, as a list or per node. A node is stated in the group when its own entry, row or sentence in the doc names the group, whatever the wording (`part of`, `in`, `owned by`, `for the Workshop Management context`). The group holds every node stated to be in it, plus a database the doc says one of them owns. A doc that names a group but states no node in it makes no group. Id: the name as written, in lowercase kebab-case.

A source that holds every node of the model makes no group (a single source root, a catch-all CODEOWNERS entry, a label every workload carries). A technical layer or tier (frontend, backend, database, infrastructure, tools, a diagram package) is never a group. A group is inside another when every node of the first is in the second and both come from the same source (nested folders, a namespace and a sub-namespace).

## Anchors

An `at` anchor's snippet is one line of its file, copied verbatim without its leading and trailing spaces. When the line is longer than 120 characters, take a contiguous part of it of at least 20 characters that holds what identifies the fact. Prefer a line that appears once in the file. Follow variable indirection to the line that holds the literal value (`LEDGER_ADDR=ledger:${LEDGER_PORT}` in an env file, not `LEDGER_ADDR` in the compose file). Anchor only into the repository's own files: never vendored, generated or dependency code (`node_modules`, `vendor`, generated stubs).

- **A node's own anchor** is one line, its declaration: the compose service key (`cart:`), the workload's `name:` in its manifest, the Terraform resource header. For a database: the line that names the database in the connection configuration in effect for this topology, deployment configuration over a default in code, taken from the first connecting node in id order. For a channel: its declaration in infrastructure (a topic resource, a creation script) when there is one, else the deployment configuration line that holds its name, else the code constant that holds it. For a shared volume: the volume's declaration, or for a host directory its first mount line in topology order. For a program with no deployment file: the line that declares its entry point.
- **An edge's anchors** are one or two:
  1. The **existence anchor**: the line whose removal would remove the edge. Prefer, in this order: the line that creates the client, connection or subscription for this target (`NewLedgerClient(conn)`, `AddDbContext`, a listener annotation, a proxy route, a subscription resource), and when the code creates a channel or connection, then a client on it, then subscribes it, the line that creates the client the code calls through (the stub, not its channel; the consumer, not its `subscribe` call); when the node does that through its own helpers, the outermost line, the wiring call in the node's code that hands this target's address or configuration over, not a line inside the helper; between candidates, a line only this target uses; else the first call site in the file with the most call sites for this edge, the first such file by path when tied. For an actor's edge, never client code: the proxy route that sends to the target when the edge goes `via` a proxy, else the ingress rule or the fixed host port.
  2. The **target anchor**, unless the existence anchor's line already holds the literal address the connection uses (host, URL, database, topic or queue name): the line where that address or name literally appears (for a database, the line that names the database; for a channel, the topic or queue name), as in effect for this topology, deployment configuration over a default in code. A logical name that configuration maps to an address doesn't count, even when it equals the target's id. For an edge through a `via`, the proxy route line that names the target; for an actor's edge, whose existence anchor is already the route, the line that holds the literal address the proxy forwards to.
- **A group's anchors**: a group stated as a whole (a namespace declaration, a CODEOWNERS line, a profile, a Helm release) has one own anchor, the line that states it; a folder group's is the build-context line of its first member in id order. A group stated per node (a label on each workload, a doc line per node) has instead one member anchor per member: the line that states that node is in it.

## Planned

Write a `planned` node or edge only when the user describes a change that is not built yet.

- **A proposal** ("Propose adding a notifications service that consumes order-placed") is edited into the model as Update edits it, with the working `wiremap/` copied to a temporary directory before any edit as its base. Write what the change adds, planned, and touch nothing else: ids, names and data by the rules above, from the user's words; a tech only when the user names it, and a group only when the user names one the model has (a group of planned members alone has no anchor); an existing node it reaches as it is, or a new outside node when the user names one. When the repository has no `wiremap/`, extract it first. Run `wiremap fmt` and `wiremap check`, and fix what check reports except a rule problem; then end with `wiremap report --base <tmp>` and its output. A planned edge that breaks a rule is a rule problem: report it.
- A proposal only adds. When the user asks to propose a removal, or a change to a built node or edge (its data, `via` or tech), say that the model can't mark one, and change nothing.
- **When the code builds a planned node or edge**, Update makes it built: it drops `planned` and adds the anchors the rules above give, a node's tech with its tech anchors and its member anchors included, keeping the planned item's id, name and data unless the code makes them otherwise. A planned item the change doesn't build stays as it is.
