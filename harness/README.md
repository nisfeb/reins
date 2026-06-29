# reins harness

A small Node daemon that bridges the local `%reins` urbit agent to local AI
agents over the pier's lick socket. It connects to the socket, announces the
drivers it can run, and then relays the ship's session requests (spawn, send,
permission decisions, kill) to the matching driver, streaming events back as
jammed nouns.

## Environment variables

| Variable        | Meaning                                                            | Default              |
| --------------- | ------------------------------------------------------------------ | -------------------- |
| `REINS_SOCKET`  | Full path to the lick socket (wins over `REINS_PIER`)              | —                    |
| `REINS_PIER`    | Pier path; socket becomes `<pier>/.urb/dev/reins/reins.sock`       | —                    |
| `REINS_DRIVERS` | Comma-separated driver list                                         | `echo,claude-code`   |

One of `REINS_SOCKET` or `REINS_PIER` is required.

## Development

```sh
npm test           # full suite
npm run typecheck  # tsc --noEmit
REINS_PIER=~/piers/zod npm start
```

## Drivers

- **echo** — test double; echoes prompts back. Useful for end-to-end checks
  without an AI agent.
- **claude-code** — drives the locally-authenticated Claude Code via the
  Agent SDK. It uses the machine's existing Claude Code login; no API key
  needed.

## Running under systemd (user unit)

```sh
cp systemd/reins-harness.service ~/.config/systemd/user/
# Edit ~/.config/systemd/user/reins-harness.service:
#   set Environment=REINS_PIER=... (and WorkingDirectory) for this machine.
systemctl --user daemon-reload
systemctl --user enable --now reins-harness
```

Logs: `journalctl --user -u reins-harness -f`

## More

Design spec: [`../docs/superpowers/specs/2026-06-10-reins-design.md`](../docs/superpowers/specs/2026-06-10-reins-design.md)
