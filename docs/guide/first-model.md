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

Next: [track changes](changes.md).
