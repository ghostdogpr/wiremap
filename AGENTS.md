# Agent instructions

Wiremap is a command-line tool that checks, reports on and draws an architecture model committed in a repository. It builds with sbt 2 and Scala 3 on JDK 25.

## Modules

- `model` holds the model: its format, parser and formatter, validator, model diff and change report. It uses fastparse. The report's golden tests include otel-demo models under `model/src/test/resources/otel/`, kept in canonical form and following the skill's rules.
- `cli` is the `wiremap` command-line tool, with the `check`, `fmt`, `report` and `view` commands that `docs/cli.md` describes. It depends on `model`, uses mainargs, and is released as a GraalVM native image. `Main.run` runs a command line and returns its exit status, so tests call it with their own streams; tests never open a browser, so they set `CI` or pass `--no-open`.

Tests in both modules use munit.

`skill/` is the agent skill that writes a model, updates it and reports a pull request's change. It points to `docs/format.md` for the syntax instead of repeating it, so when you change the format or the CLI's commands, check the skill too.

## Building and testing

- Run sbt with `sbt --client <command>`. Run `sbt --client reload` on its own when the build changes, and `sbt --client shutdown` before a command that needs new environment variables or JVM options.
- `test` runs the tests of both modules.
- `fmt` formats the sources and the build, and `check` verifies the formatting. Run `fmt` before you finish.
- `cli/nativeImage` builds the native image at `target/out/jvm/scala-3.9.0/wiremap-cli/native-image/wiremap`. The plugin downloads GraalVM through Coursier, or uses `GRAALVM_HOME` when it is set. The version printed by `wiremap --version` is the build's `version`.

## Scala

- Scala 3 code uses braces, never the indentation syntax, because the build compiles with `-no-indent`.
- Do not call operations that throw on inputs the type allows, such as `.head`, `.get`, `Map#apply`, casts and non-exhaustive matches.
- Import names explicitly when they fit on one line; otherwise use a wildcard.
- Scaladoc goes on types only, with no `@param`: one short sentence on what the type is. Adding a field to a type doesn't extend its Scaladoc.

## Docs

- Markdown docs put each paragraph and list item on one line, never hard-wrapped.
