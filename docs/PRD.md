# PRD: denoise

An Android app that shows your Spaces and lets you use their terminals, over SSH.

Draft, 2026-12-23. When the code and this document disagree on purpose, update this document in the same PR.

## Summary

dense is the macOS window onto your Spaces. It stores nothing: dennet holds the Spaces, tabs and Dens, and each den keeps one terminal running. So a second client can show the same things without copying or syncing anything.

denoise is that second client, for an Android phone. The Mac is for focused work. The phone is for getting to the point: your agents do the work, and denoise puts the ones that need you first. That is where the name comes from. It has nothing to do with images or audio.

denoise opens one SSH connection to your Mac and uses it to talk to the same dennet and the same dens that dense talks to.

| program | job |
|---|---|
| dense | the window on macOS |
| **denoise** | the window on Android |
| dennet | the state: Spaces, Surfaces, Dens |
| den | runs one program and keeps its terminal |

## The problem

Coding agents run for a long time in dense. They stop when they need an answer, and you only find out at the Mac. Away from it, you can't see which agent is waiting, or answer it.

## Goals

1. See all Spaces on the phone, with the same tree, order, badges and state dots as dense.
2. See quickly which Spaces need you.
3. Open a terminal tab, read it, scroll back, and type into it.
4. Reach the Spaces of other machines that your Mac's dennet knows as Hosts.
5. Install nothing new on the Mac. It needs only sshd, dennet and den.
6. Survive bad networks: when the phone changes network or wakes up, denoise reconnects by itself and nothing is lost.

## Not in version 1

- **A web client.** It would need an HTTP server on the Mac, with its own login. SSH already solves both.
- **iPhone and tablets.** Nothing here prevents them, but they are not designed for.
- **Extension panels** (dowt and others) and **web tabs**. They are listed, but denoise says it can't show them yet. dowt's badges do show, because they are stored on the Space.
- **Tabs side by side.** Glued tabs show as separate tabs.
- **Editing the tree**: moving, renaming, archiving or deleting Spaces.
- **Notifications while the app is closed.** See Open questions.
- **Play Store release.** It is installed as an APK.

## How you use it

**First start.** You enter the SSH address of your Mac (`user@host`, its Tailscale name). denoise makes an SSH key on the phone and shows the public half, to add to `~/.ssh/authorized_keys` on the Mac. On first connection it shows the Mac's host key fingerprint, and you accept it. If that key ever changes, denoise refuses to connect and says why.

**Spaces.** The first screen is the Space tree. Each row has the title, subtitle, badges and state dot. A "Needs you" section at the top lists the Spaces with a program that is blocked, failed, or done and not looked at yet, with the program's own message, such as "Run make test?".

**A Space.** Tapping one shows its tabs. Swiping moves between them.

**A terminal.** It fills the screen. Above the keyboard is a row with the keys a phone lacks: Esc, Tab, Ctrl, arrows, and a few more. A text box lets you write or dictate a longer message before sending it, because typing directly into a terminal works badly with autocorrect. Pinching changes the font size.

## How it works

```mermaid
flowchart LR
  subgraph phone["Phone"]
    UI["denoise<br/>Compose UI"] --- VT["libghostty-vt"]
    UI --- SSH["SSH client"]
  end
  subgraph mac["Mac"]
    SSHD["sshd"] --> DN["dennet socket"]
    SSHD --> D["den sockets"]
  end
  SSH -- "one connection, over Tailscale" --> SSHD
  subgraph other["A Host"]
    DN2["dennet, dens"]
  end
  SSHD -. "ssh -W, run on the Mac" .-> DN2
```

### Connection

dennet and every den listen on Unix sockets on the Mac. OpenSSH can connect a client to a Unix socket on the server (channel type `direct-streamlocal@openssh.com`). dennet already reaches remote Hosts this way, with `ssh -W <socket>`. denoise does the same, with all of its channels on one SSH connection.

SSH is the only login. Neither dennet nor den gets a network port.

### State, from dennet

- denoise finds dennet's socket by running the same small shell probe that dennet uses for Hosts.
- It speaks the Kubernetes-style HTTP API over that channel: list, then watch, for `spaces`, `surfaces`, `dens` and `hosts`.
- When a watch ends, it continues from the last version seen. On `410 Gone` it lists again.
- Objects with a `deletionTimestamp` are hidden, as dense does.
- "Needs you" comes from `status.programStatus` on each Den.
- Nothing is stored on the phone except the connection settings and the key. The last tree seen may stay on screen while reconnecting, clearly marked as old.

### Terminals, from den

denoise connects straight to the socket named in the Den's `status.socket` and speaks den's own protocol: length-prefixed frames, documented in den's `src/proto.zig`. It does not run `den attach`, so it needs no login shell on the Mac.

1. denoise sends `attach` with its size.
2. den sends a `snapshot` that rebuilds the screen and recent scrollback.
3. den then sends live output. denoise sends `input` and `resize`.

Both snapshot and output go into libghostty-vt, the terminal engine dense is built on. It keeps the screen, and denoise draws it. libghostty-vt can also encode keys. It does not draw, so the drawing code is denoise's own.

After a disconnect, denoise attaches again and gets a new snapshot.

### Terminal size

One den has one size. This matters because a phone is much narrower than a Mac window.

den already has a rule: the client that last attached, resized or typed sets the size. So opening a tab on the phone makes the terminal phone-sized on the Mac too, until you type on the Mac again or the phone leaves.

denoise uses den's two attach modes:

- **Reading** (default): watch-only. The Mac's size does not change. denoise shows the terminal at its real width, scaled to fit, and you can zoom and pan.
- **Typing**: read-write. Tapping "Type here" makes the terminal fit the phone. Leaving the tab gives it back.

**This needs a small change in den.** Today den never tells a client the terminal's current size, so a watch-only client can't know how wide to draw. den should send `cols` and `rows` in its `event` frame, after the snapshot and on every change. A typing client needs it too, for when the Mac takes the size back. Until then, M0 asks the tty of den's program once, with `stty size`, and doesn't notice later changes.

### Other machines

- **State** needs nothing new. dennet forwards requests for a Host's namespace.
- **Terminals** can't go through dennet yet: forwarding attach is still on its to-do list. Until then, denoise asks the Mac to run `ssh -W <den socket> <spec.ssh>`. This uses the Mac's own SSH config and keys, so aliases in `spec.ssh` work and the phone's key is only needed on the Mac.

## Security

The phone's key opens a shell on your Mac. Whoever can use it can do anything you can do there.

- The key is made in the Android Keystore and can't be copied off the phone.
- Using it requires unlocking with fingerprint or screen lock when the app opens.
- Host keys are checked, as described above.
- Terminal output is untrusted. Links open only after a tap, and programs can't read the clipboard.
- Losing the phone means deleting one line from `authorized_keys`, and removing the phone from Tailscale.

## Technology

| part | choice | why |
|---|---|---|
| App | Kotlin and Jetpack Compose | Native, and the normal way to write Android apps |
| Terminal | libghostty-vt through JNI | Same engine as dense. Its build already has Android support, and other Android apps use it |
| SSH | ConnectBot's `cbssh` | Kotlin, active, Apache 2.0. See the gap below |
| HTTP | OkHttp over an SSH channel | It accepts custom sockets, and dennet speaks HTTP/1.1 and HTTP/2 there |
| Build | GitHub Actions makes the APK | No Android SDK needed on the Mac, as in `android-speech-lab` |

**Android version:** 17 (API 37) or later. Nothing older is supported, so there is no compatibility code. Android 17 asks the user before an app may connect to the local Wi-Fi network. Its documentation says VPNs such as Tailscale are exempt.

**Gap in `cbssh`:** its message definitions include Unix socket channels, but its public API opens only TCP ones. Either add the call there and offer it upstream, or start with a workaround: run `nc -U <socket>` on the Mac through a normal SSH command. M0 uses the workaround. Each socket then costs one SSH session, and sshd allows 10 per connection by default (`MaxSessions`), so M1 should add the call.

## Milestones

**M0: prove the risky parts.** No real UI. An APK that connects over Tailscale, lists Spaces, and draws one den's snapshot with libghostty-vt. *Done when it works from the phone on mobile data.*

**M1: read.** Setup screen, key, Space tree with live updates, "Needs you", and watch-only terminals with scrollback. Includes the den size change. *Done when you can tell from the phone which agent is waiting, and why.*

**M2: type.** Read-write attach, key row, text box, resize, automatic reconnect. *Done when you can answer an agent and see it continue. This is version 1.*

**M3: other machines.** Hosts, through `ssh -W` on the Mac.

**Later, in no order:** new tabs and new Spaces, notifications, Extension panels, web tabs.

## How we know it works

- Opening the app shows current Spaces within 3 seconds on mobile data.
- Opening a terminal shows its screen within 1 second after that.
- Switching from Wi-Fi to mobile data recovers within 5 seconds, with no lost output.
- Reading a tab on the phone never changes its size on the Mac.
- A test feeds recorded den frames through the protocol code, so protocol changes in den are caught without a phone.

The times are targets, not measurements.

## Risks

| risk | what we do |
|---|---|
| The Mac is asleep, so nothing answers | Say so plainly. Keeping it awake is a Mac setting |
| Tailscale's built-in SSH server may not forward Unix sockets the way OpenSSH does | Test in M0. Otherwise use macOS's own sshd over Tailscale |
| `cbssh` can't sign with a Keystore key | Test in M0, before building the setup screen |
| Drawing the terminal ourselves is slow | Draw only changed rows. Measure in M0 |
| den's protocol has no version number, so an update could break denoise | Update denoise with den. Add a version if this happens |

## Open questions

1. **Notifications.** Android stops background connections to save battery. A notification needs either a permanent connection, with a permanent notification and some battery use, or something on the Mac that sends a push. The second breaks "install nothing new". Decide after using version 1.
2. **Is "Reading" the right default?** It protects the Mac's layout, but wide terminals are small on a phone. M1 will show.
