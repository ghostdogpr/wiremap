# Track changes

## Keep the model up to date

Add the line your agent proposed after the first model to your `AGENTS.md` (or `CLAUDE.md`), and it updates the model with every change to the architecture:

> A change to the architecture (a service, job, store, channel or external system, a call or connection between them) also updates `wiremap/`: use the wiremap skill's Update mode, then run `wiremap check`.

Updates follow your [conventions](first-model.md#customize-the-extraction) too, and propose new ones when a change needs new choices.

## See what a change does

The model is committed with the code, so a pull request that changes the architecture also changes `wiremap/model.txt`, and that diff reads on its own. Here the bookshop starts shipping orders through Kafka:

```diff
--- a/wiremap/model.txt
+++ b/wiremap/model.txt
@@ -2,4 +2,9 @@ service orders on go {
   call payment-provider
   write orders-db
+  publish order-placed
+}
+service shipping on java {
+  call carrier
+  consume order-placed
 }
 service web on typescript {
@@ -10,4 +15,6 @@ job sales-report on sql {
 }
 store orders-db on postgres
+channel order-placed on kafka
+external carrier outside
 external payment-provider outside
 actor user {
@@ -20,4 +27,8 @@ group checkout {
   member web
 }
+group fulfilment {
+  member order-placed
+  member shipping
+}
 
 rule no edge to payment-provider except from orders
```

`wiremap/evidence.txt` changes with it, with the anchors of each new node and edge.

For a report of the change, ask your agent:

> What does this change do to the architecture?

It compares the model before and after the change and prints the report, ready for the pull request:

````markdown
### Architecture change

```diff
+ orders publish order-placed
+ service shipping on java
+ shipping call carrier
+ shipping consume order-placed
+ channel order-placed on kafka
+ external carrier outside
+ group fulfilment
+ group fulfilment member order-placed
+ group fulfilment member shipping
```
````

`wiremap report --link` ends the report with a link that opens the change in the viewer this site hosts: the change travels in the link itself, after its `#`, and never reaches a server. The link holds the anchors' snippets, lines copied from your code and configuration, so anyone you give it to can read those lines. Ask it to open the change in the viewer, and the Change tab plays it:

<WiremapDemo view="change" />

::: tip
The repository doesn't need a model yet: the agent then models only what the change touches, in a temporary directory, and writes nothing in the repository.
:::

## Propose a change

Ask your agent:

> Propose adding a notifications service that consumes order-placed.

It writes the new nodes and edges as `planned`, with no anchors since nothing is built yet, and prints the report:

````markdown
### Architecture change

```diff
+ service notifications planned
+ notifications consume order-placed planned
```
````

The Change tab draws planned nodes and edges dotted:

<WiremapDemo page="bookshop-proposal" view="change" />

Once the code builds them, the next update drops `planned` and adds their anchors, and lists what is still planned.

Next: [enforce rules](rules.md).
