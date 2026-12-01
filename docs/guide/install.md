# Install

## Claude Code

```
/plugin marketplace add ghostdogpr/wiremap
/plugin install wiremap@wiremap
```

This installs the skill and the `wiremap` command, which downloads its binary the first time Claude runs it.

::: info
The plugin's `wiremap` is on the `PATH` of Claude's shell only. To run `wiremap` in your own terminal, install it as below; that one takes precedence. To update the plugin's binary, ask Claude to run `WIREMAP_UPDATE=1 wiremap --version`.
:::

## Codex

```bash
codex plugin marketplace add ghostdogpr/wiremap
codex plugin add wiremap@wiremap
```

This installs the skill; install the command as below.

::: tip
If `wiremap` is missing, the skill asks before running the install script for you.
:::

## Other agents

The skill is a standard, self-contained `SKILL.md` folder, so any agent with skills support (Cursor, Gemini CLI, OpenCode and others) can use it. Install it with the [`skills`](https://github.com/vercel-labs/skills) command:

```bash
npx skills add ghostdogpr/wiremap
```

It asks which agents to install it for. Or copy [`skills/wiremap/`](https://github.com/ghostdogpr/wiremap/tree/main/skills/wiremap) into your agent's skills folder.

Then install the command as below.

## Terminal

```bash
curl -fsSL https://raw.githubusercontent.com/ghostdogpr/wiremap/main/install.sh | sh
```

This installs `wiremap` in `~/.local/bin` on Linux and macOS; set `WIREMAP_INSTALL_DIR` to install it elsewhere.

::: warning Linux
The binary needs glibc 2.34 or later (Ubuntu 22.04, Debian 12, RHEL 9 and later) and zlib.
:::

On Windows, put `wiremap.exe` from the [latest release](https://github.com/ghostdogpr/wiremap/releases/latest)'s `wiremap-windows-x86_64.zip` on your `PATH`.

::: warning Windows
`wiremap check` expects LF line endings in the model files: add `wiremap/** text eol=lf` to `.gitattributes`.
:::

Next: [your first model](first-model.md).
