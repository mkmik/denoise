# Spaces and state

## Where the list comes from

dennet has an HTTP API in the style of Kubernetes. denoise *watches* it: it asks
once, gets everything there is, and then gets each change as it happens. So the
list on the phone is always up to date, and denoise doesn't have to ask again and
again.

It watches five kinds of objects:

| object | what it is |
|---|---|
| `spaces` | the Spaces |
| `surfaces` | the tabs |
| `dens` | the terminals, and what their programs say |
| `hosts` | other machines that dennet knows |
| `extensions` | the tools that draw panels |

When you make a Space, a tab or a terminal, denoise sends the same request that
dense sends.

## Where "Needs you" comes from

A program can tell its terminal what it is doing: working, done, blocked or
failed. Claude Code does this. The terminal is a den, so den knows, and tells
dennet. denoise reads it there, in `status.programStatus` of each Den.

The message, such as "Run make test?", comes from the program, too.

If a program doesn't report anything, denoise can't know that it waits.

## What the phone remembers

denoise doesn't keep your Spaces. It only stores:

- the connections, their fingerprints, and the SSH keys
- your settings: the font, the theme, the keys in the bar, the speech model, the voice
- the mode of each terminal, Interact or Watch
- what is folded in the list, and the filter
- which Spaces you opened, and for how long
- which changes you saw in "What's New"

When the connection drops, the last list stays on screen, with a line that says
it may be old.

## Details for developers

- When a watch ends, denoise starts a new one, which sends everything again. To
  go on where the old one stopped would save data. But it needs more code, and a
  way out when dennet has forgotten that point.
- All requests share one connection, with HTTP/2.
- An older dennet may not know a resource, such as `extensions`. That list is then
  empty.
- An object with a `deletionTimestamp` is hidden, as in dense.
- **`@today`** needs to know which Spaces you worked in. dense writes that in its
  settings on the Mac, not in dennet. While the filter names a day, denoise reads
  it on each connected Mac every 30 seconds, with
  `defaults read pub.mkm.dense dense.visits.<day>`. It adds the Spaces that were
  on the phone's screen for 10 seconds or more. dense doesn't see those.
