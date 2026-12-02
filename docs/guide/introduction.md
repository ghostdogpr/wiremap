# Introduction

Wiremap keeps a model of your system's architecture in your repository: the services and scheduled jobs, the stores and channels they use, the outside systems they call, and the data that moves between them.

- Your agent writes the model from the code and updates it with each change.
- Every fact points to the line of code that makes it. `wiremap check` fails when that line is no longer in its file, or when an edge breaks one of your rules.
- `wiremap report` and `wiremap view` show what a pull request changes.

Here is the model of a small online bookshop. Hover or tap a node, and try the Data and Change tabs:

<WiremapDemo view="map" />

## Limits

- `check` finds each anchored line in its file, but doesn't prove that the code still does what the line says: a line can stay while the code around it changes. Updating the model with each change, as your agent does, re-reads the code the change touches.
- It doesn't check that the model is complete: what the model leaves out has no anchor to check.
- It doesn't read runtime traces: everything comes from the repository's files.
- It gives no verdict on a change: it shows what changed, and your rules say what's forbidden.
- Two agents extracting the same repository for the first time agree on the nodes and edges, but can name the data differently. [Conventions](first-model.md#customize-the-extraction) settle such choices, and updates keep the names the model already has.

Next: [install Wiremap](install.md).
