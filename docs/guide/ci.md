# Set up CI

The Wiremap GitHub Action checks the model on every pull request, and shows what the pull request changes in the architecture.

Add this workflow as `.github/workflows/wiremap.yml`:

```yaml
name: Wiremap
on: pull_request
permissions:
  contents: read
  pull-requests: write
jobs:
  wiremap:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v6
        with:
          fetch-depth: 2
      - uses: ghostdogpr/wiremap@v0.2.0
```

`fetch-depth: 2` fetches the merge commit that GitHub builds for the pull request and its parents, which the action compares. Keep the checkout's default `ref`. The action runs on Linux and macOS. It works on github.com, not on GitHub Enterprise Server.

## What it does

The action looks at each folder that has a `wiremap/model.txt` and that the pull request changes, in its code or in its model. In a monorepo, that can be several folders. When there is none, it downloads nothing and the job passes.

For each of these folders, it:

- **Checks the model** with `wiremap check`. The job fails when an anchored line is gone, an edge breaks a rule or the model doesn't follow the format, and its log lists the problems.
- **Reports the change** from the pull request's base, as [`wiremap report`](../reference/cli.md#report) does, with a link that opens it in the viewer. A pull request stacked on another one reports only its own change.

The report goes to the job summary and to one comment on the pull request, which later pushes update. When the architecture doesn't change, there is no comment, and an earlier one is updated to say so. When a change can't be reported, the report says so. The job still passes when only the base's model can't be read, so that a pull request can repair it.

::: warning
The report and its link hold the anchors' snippets, lines copied from your code and configuration. Anyone who can read the pull request, or who gets the link, can read those lines.
:::

::: info
A model can have anchors in files outside its folder, with a path that starts with `/`. When a pull request changes only those files, the action doesn't check that model.
:::

## Forks and Dependabot

GitHub gives pull requests from forks and from Dependabot a token that can't write, so the action can't comment on them. The job then logs a warning and the report is in the job summary.

## Host the viewer yourself

The report links to the viewer that this site hosts. The change travels in the link itself, after its `#`, and never reaches the server. To use a viewer of your own, host the page [`docs/public/view/index.html`](https://github.com/ghostdogpr/wiremap/blob/main/docs/public/view/index.html) from the same release as the action, and give its address:

```yaml
      - uses: ghostdogpr/wiremap@v0.2.0
        with:
          viewer-url: https://bookshop.example.com/wiremap/
```

## What the check can't see

`wiremap check` finds a line that is gone, not a line that is new. When the code of the bookshop's `web` starts to call `shipping` and the model stays the same, the check passes. Two texts to copy cover this.

The first goes in your `AGENTS.md` (or `CLAUDE.md`), so that the agent that writes the code also updates the model:

```markdown
A change to the architecture (a service, job, store, channel or external system, a call or connection between them) also updates `wiremap/`: use the wiremap skill's Update mode, then run `wiremap check`.
```

The second goes in the instructions of the bot that reviews your pull requests, whichever you use:

```markdown
Check that the Wiremap model still matches the code.

A folder with a `wiremap/model.txt` has a model of its architecture: nodes (services, jobs, stores, channels, external systems) and edges between them (`call`, `read`, `write`, `publish`, `consume`). If no file changed by this pull request is in such a folder, stop here and report nothing.

For each such folder, read `wiremap/model.txt` as the pull request leaves it, and `wiremap/conventions.md` when it exists. Then read the diff, and report:

- a node or an edge that the diff adds to the code and that the model doesn't have;
- a node or an edge that the diff removes from the code and that the model still has.

For each one, give the node, or the edge as the model would write it (`web call shipping`), and quote the line of code that proves it. Report nothing you can't prove with a line.

When the diff adds an edge to a service, store or channel of a model in another folder of this repository, that model needs the edge too, from an `outside` node. Report it when it is missing there.

Don't report:

- what `wiremap/conventions.md` leaves out;
- tests, mocks, load generators, CI and build steps, and tools used only in development;
- a message broker, whose topics and queues are the nodes, or a proxy that only forwards requests, which is a `via` on the edge;
- another endpoint, table or route of an edge the model already has;
- calls that only fetch secrets, credentials or settings;
- telemetry: traces, metrics, logs, profiles;
- a `read` of a store that the node already has a `write` to, since a write may also read;
- what `wiremap check` finds: a line in `wiremap/evidence.txt` that is gone from the code, an edge that breaks a rule, a mistake in the format.
```
