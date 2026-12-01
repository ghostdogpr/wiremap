# Introduction

Wiremap keeps a model of your system's architecture in your repository: the services, the stores and channels they use, the outside systems they call, and the data that moves between them.

- Your agent writes the model from the code and updates it with each change.
- `wiremap check` fails when the model no longer matches the code, or when an edge breaks one of your rules.
- `wiremap report` and `wiremap view` show what a pull request changes.

Here is the model of a small online bookshop. Hover or tap a node, and try the Data and Change tabs:

<WiremapDemo view="map" />

::: info What Wiremap doesn't do
- It doesn't check that the model is complete: `check` proves what the model says, not what it leaves out.
- It doesn't read runtime traces: everything comes from the repository's files.
- It gives no verdict on a change: it shows what changed, and your rules say what's forbidden.
:::

Next: [install Wiremap](install.md).
