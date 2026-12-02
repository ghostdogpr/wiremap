# Your first model

In your repository, ask your agent:

> Extract a Wiremap model of this repository.

It writes `wiremap/model.txt` and `wiremap/evidence.txt`, and ends with the choices it made for you to review.

```bash
wiremap check
wiremap view
```

`check` prints nothing when every fact still matches the code, and `view` opens the model in your browser. Here is the model of a small online bookshop:

<WiremapDemo view="map" />

Open the Data tab to follow one piece of data, like the customer's personal data.

Commit `wiremap/` with your code.

## Customize the extraction

The agent follows the skill's extraction rules, and where they leave a choice open, it makes one and lists it among its choices. To settle a choice your way, write it in `wiremap/conventions.md`, next to the model, and commit it with the model. Every extraction, update and report reads it first, and a convention wins over the skill's rules where they differ. It is free-form Markdown, one convention per bullet:

```markdown
- The topology is deploy/compose.yaml with deploy/compose.prod.yaml.
- Leave out the admin service and every call to or from it.
- Name the actor for bookshop staff `staff`.
- Each folder under services/ is a group.
```

At the end of an extraction, the agent proposes its choices as conventions and writes the ones you accept, so the next run makes the same choices. An update does the same when it makes new ones.

::: tip
You can also edit the skill itself, but your edits then conflict with each new version of it. Conventions keep your choices in your repository, and the skill updates cleanly.
:::

Next: [track changes](changes.md).
