# The wiremap command

`wiremap` checks, formats, reports on and draws the model of one repository, as [the format](format.md) describes it.

```
wiremap check [--root <dir>]
wiremap fmt [--root <dir>]
wiremap report --base <base> [--link] [--root <dir>]
wiremap view [--base <base>] [--out <file> | --link] [--no-open] [--root <dir>]
```

Every command works on the repository root given by `--root`, the current directory by default. It doesn't look for `wiremap/` in parent directories, but `check` reads an anchor path that starts with `/` from the git root at or above it, so `--root services/billing` checks the model of one directory of a monorepo. Each problem's location and each file `fmt` prints start with `--root` as given, or with `--base` for the base's problems, so they hold from the current directory. When the base is a commit, they start with it, a colon and `--root`, such as `main:services/billing/wiremap/model.txt`.

The exit status is 0 on success, 1 when a model has problems or a directory or file can't be read or written, and 2 on a wrong command line. `wiremap --help` prints the usage and `wiremap --version` the version.

## check

`check` validates the model and evidence against the repository. It prints one `file:line: message` line per problem, then the number of problems. A rule violation is followed by the anchors of the edge that breaks the rule, and an anchor that doesn't hold by its text, each on an indented line. On a valid model it prints nothing.

## fmt

`fmt` rewrites `wiremap/model.txt` and `wiremap/evidence.txt` in canonical form and prints each file it changed. It changes only layout and order. When either file doesn't parse, it prints the syntax problems and changes neither file. There is no check mode: `check` already fails on a file that isn't canonical.

## report

`report --base <base>` prints, in Markdown on stdout, what changed from the model at `<base>` to the model at `--root`, as its files are, committed or not. A base without `wiremap/` is an empty model, so the change that adopts Wiremap reports everything as added. Of the base, only `wiremap/model.txt` is read. The files that are read only need to parse: `report` doesn't validate them.

`<base>` is one of:

- **A directory:** the repository root of the model before the change, such as another checkout.
- **A commit:** a branch, a tag, a commit id or an expression such as `HEAD~1`. The model is read from the git history, at the path of `--root`, through the `git` command, which must be on the `PATH`. It is that commit's model, so when `main` has moved on since the branch started, give the commit they share: `wiremap report --base "$(git merge-base main HEAD)"`. A shallow clone, as CI often makes, has only the commits it fetched.

When a name is both, the directory is used: `refs/heads/<name>` gives the branch.

The report is a title and one `diff` block in the model's syntax, with a line for each node, edge, group, group member and rule that is added or removed:

````markdown
### Architecture change

```diff
- orders write orders-db
+ orders write orders-db via pgbouncer
+ service shipping on java
+ shipping consume order-placed
+ group fulfilment
+ group fulfilment member shipping
```
````

A changed node or edge is a `-` line, then a `+` line. An edge's line starts with its source, and a member's with its group. Nodes come first, then groups, then rules, in the head's order, the removed ones first.

When only anchors, comments or the order of lines changed, the report says "No architecture change." in place of the block.

With `--link`, the report ends with a line `[Open in the viewer](<link>)`, which opens the change on the Change tab of the viewer that the docs site hosts, https://ghostdogpr.github.io/wiremap/view/. The link carries the whole page's data, compressed, after its `#`: browsers never send that part to a server, and the hosted page loads nothing else. The data holds the anchors' snippets, lines copied from the repository's files: anyone who has the link, or a viewer page, can read those lines. The link also carries the version of the data, and the hosted page opens only links of its own version, so a link made by an older or newer `wiremap` says so and asks for `view` instead. The model of the OpenTelemetry demo, about 20 nodes with their anchors, gives a link of 6 to 10 KB.

## view

`view` writes the viewer page, a self-contained HTML file, and prints its path. With `--base <base>`, the page also shows the change from the model at `<base>`, as for `report`. The page goes to `--out`, or `wiremap.html` in the current directory. Only the files need to parse.

When the model has no groups, at least one outside node and at least two nodes that aren't outside, actors aside, the Map draws a boundary around those nodes, named after the directory `--root` names. The boundary is not part of the model: no other tab, and no report, shows it.

The Map draws three or more outside externals that the same nodes reach in the same ways, with no edges of their own and in no group, as one node such as "31 outside systems", whose panel lists each of them, and the Change tab bundles only those the change leaves as they were. A service, job, store or channel with no name and a dotted id is labelled on the Map and the Change tab with the last segments of its id, as few as keep labels apart, such as `Order` for `net.example.orders.domain.Order`.

`view` then opens the page in the default browser, through `xdg-open`, `open` or `start`, except with `--no-open` or when the `CI` environment variable is set. If the browser can't be opened, the path printed is all there is, and the exit status is still 0.

With `--link`, `view` writes no page and opens nothing: it prints the link to the hosted viewer that `report --link` prints, on the Change tab with `--base` and on the Map without it.
