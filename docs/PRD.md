# PRD: denoise

An Android app that shows your Spaces and lets you use their terminals, over SSH.

Draft, 2026-12-23. When the code and this document disagree on purpose, update this document in the same PR.

## Summary

dense is the macOS window onto your Spaces. It stores nothing: dennet holds the Spaces, tabs and Dens, and each den keeps one terminal running. So a second client can show the same things without copying or syncing anything.

denoise is that second client, for an Android phone. The Mac is for focused work. The phone is for getting to the point: your agents do the work, and denoise puts the ones that need you first. That is where the name comes from. It has nothing to do with images or audio.

denoise opens one SSH connection to your Mac and uses it to talk to the same dennet and the same dens that dense talks to. With several machines, it does that for each of them at the same time.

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
2. See quickly which Spaces need you, and get a notification about it if you want one.
3. Open a terminal tab, read it, scroll back, and type into it.
4. Reach the Spaces of several machines: those that you connect to, and those that their dennets know as Hosts.
5. Install nothing new on the Mac. It needs only sshd, dennet and den.
6. Survive bad networks: when the phone changes network or wakes up, denoise reconnects by itself and nothing is lost.

## What it does not do

- **A web client.** It would need an HTTP server on the Mac, with its own login. SSH already solves both.
- **iPhone and tablets.** Nothing here prevents them, but they are not designed for.
- **Tabs side by side.** Glued tabs show as separate tabs.
- **Editing the tree**: moving, renaming, archiving or deleting Spaces. You can only add to it.
- **Play Store release.** It is installed as an APK.

## How you use it

**First start.** You enter the SSH address of your Mac (`user@host`, its Tailscale name). denoise makes an SSH key on the phone and shows the public half, to add to `~/.ssh/authorized_keys` on the Mac. On first connection it shows the Mac's host key fingerprint, and you accept it. If that key ever changes, denoise refuses to connect and says why. The connection's settings then let you compare the new key and accept it.

**Connections.** Settings has a list of them, where you add, change, switch off and remove them. Each one connects by itself and has its own state, so a machine that is asleep doesn't get in the way of the others. A connection has an address and, if you want, a name. Each one uses one of the phone's SSH keys.

**SSH keys.** Settings has a list of them, too. The first one is made on first start. When you make another, you give it a name and choose whether it asks for your fingerprint. A key's page says when it was made, last used and copied, and where it works: denoise asks every machine. "Add and use" moves a connection to the key. denoise adds it to `~/.ssh/authorized_keys` over the connection that is there, makes sure that it works, and only then switches. The old key keeps working until you delete it. Some machines keep their keys elsewhere. denoise notices, takes its line back, and says that you have to add the key there yourself. You can delete a key that no connection uses, and its line on the machines with it.

**Spaces.** The first screen is the Space tree. Each row has the title, subtitle, badges and state dot. Folding a row only changes the phone, which remembers it. A row that you didn't fold or unfold on the phone is as it is in dense. A "Needs you" section at the top lists the programs that are blocked, failed, or done and not looked at yet, with the program's own message, such as "Run make test?". Each Host has its own part of the list, which can be folded, too. With more than one connection, so has each connection, and "Needs you" has the programs of all of them. The menu makes a new Space.

**Finding a Space.** There are two ways, both always on screen with the tree. Both look at all connections.

- **Go to a Space**, at the top, is dense's Open Space (⌘K). Type a part of a name and tap the Space, or press Go for the first one. Before you type, it lists the Spaces you opened last on this phone. It also looks at what is above a Space, at tags, and at pasted links, and it finds folded Spaces.
- **The filter**, at the bottom as in dense, narrows the tree and "Needs you", and stays until you clear it. It understands what dense's filter does: a part of a title, `#tag`, a pasted link, `@today`, `@yesterday` and `@2026-12-11`. Buttons above the field put in the day, so you don't have to type it. A tap on its icon switches it off and on. While it is on, everything is unfolded, and your folds come back after it.

A Space's own screen has neither, to leave the room to the terminal.

**A Space.** Tapping one shows its tabs. Swiping moves between them. One line above them has the Space's name, as far as it fits, and the tabs: dense's icon for what each one shows, and its number. A dot marks a tab whose program works or needs you. Tapping the name shows it whole, with the titles of the tabs below it, to tap. There you can also rename the Space. The menu makes a new terminal, a new web tab, or a Space inside this one. It also renames the Space and the tab on screen. A tab without a title shows the one its program sets. What dense shows in boxes beside the tree, such as dowt's panel, comes after the tabs.

**A terminal.** Under it is a bar. At its left end a button shows which of two modes the terminal is in, and changes it:

- **Watch** (an eye). The terminal keeps the size it has on the Mac, because not every program can cope with another one. Pinch to zoom, drag to move and to scroll back. Nothing you do reaches the program. The bar says so, and so does a tap on the terminal.
- **Interact** (a mouse's arrow, filled). The terminal fits the phone. What you type goes straight into it, and so do taps. A terminal has only one size, and whoever used it last sets it. So when someone uses it on the Mac meanwhile, denoise shows it at the Mac's size and says so. A tap or a key gets it back, and so does coming back to the tab. Leaving is not using: when you look at another tab or app, or lock the phone, the terminal keeps the phone's size until someone uses it on the Mac. So nothing is drawn anew when you come back. The button that goes back to Watch does give the size back.

Each terminal keeps its mode, also when denoise is closed. A terminal starts in Interact. To start in Watch instead, switch off "Interact when opened" in Settings. A terminal that you make on the phone always starts in Interact. The setting doesn't change terminals for which you chose a mode with the button. Nothing else changes the mode: not the back gesture, not the keyboard.

While you interact, the rest of the bar has keys that a phone lacks, such as Ctrl, Esc and Tab, as many as fit. A button with three dots opens a panel with the others, over the terminal. It stays open until you close it, so that you can press several. "Choose keys for the bar" in it lets you tap a place in the bar, and then the key you want there. The key that was there takes the other one's place. Two buttons are at the right end of the bar. One opens and closes the keyboard. Nothing else opens it, so that you can tap what a program shows. The keyboard has its normal keys. "Number row on the keyboard" in Settings asks it for a row of numbers at the top, which makes the keys smaller. The other opens a box where you write or dictate a longer message before sending it, because typing directly into a terminal works badly with autocorrect. The bar always has the same height, and the box starts with one line and grows over the terminal, so neither changes the terminal's size. The part with the cursor moves up to stay in view. Pinching changes the text size. Tapping a link offers to open it. Programs that use the mouse get the rest, while you interact: a tap is a click, a tap with two fingers is a click with the right button, and holding a finger still before moving it is a drag. Moving it at once turns the wheel, or scrolls back. Holding a finger on a terminal and lifting it shows its text in a box, where you select and copy it as in other apps. The box has what is on the screen, so scroll there first.

**Dictation.** It is off until you turn it on in Settings. That downloads a speech model, and shows how far it is. If the download stops, turning it on again goes on from there. Then the box for messages has a microphone. Tap it, speak, and tap it again: the text goes where the cursor was. If you select a word first, what you say replaces it. While you speak, moving bars show how loud it is, and the current phrase is in grey under the message. The grey text can still change. After a pause of 1.5 seconds, or 15 seconds without one, it becomes part of the message. You can correct that at once, and the next phrase still goes after the last one. denoise doesn't send anything by itself, because the model makes mistakes. If you don't need to check the text, tap send while you dictate: the microphone goes off, and the message goes as soon as it is written down. If dictation fails or hears nothing, the message stays in the box. The microphone also goes off when you close the box, look at another tab or leave the app, and after 5 minutes. What you said until then is still written down. Under the switch you choose the speech model. If dictation is on, choosing one that the phone lacks downloads it. Models chosen before stay, so that you can compare them. Turning dictation off deletes only the chosen one.

**Text.** Settings shows the font of the terminals and the size of the letters. Tapping one closes the settings and goes to the terminal that you interacted with last, with a slider and the fonts over the top of the screen. The terminal changes while the slider moves. A box next to it takes any size, such as 11.25. When there is no terminal to go to, the slider comes with a few lines of its own. The fonts are Android's own, Inconsolata, which comes with denoise, and one from a file on the phone. Android has no fonts that you install for all apps. What a font lacks comes from Android's.

**Staying connected.** denoise stays connected while you use other apps or lock the phone. A permanent notification says so, and has a button to disconnect. After that, the last tree seen stays, with a button to connect again.

**Coming back.** The tree keeps its place while a Space is on screen, and marks the Space you come back from.

**Alerts.** They are off until you turn them on in the menu. Then denoise shows a notification when something new needs you. Tapping it opens the tab.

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
  SSH -- "one connection per machine, over Tailscale" --> SSHD
  subgraph other["A Host"]
    DN2["dennet, dens"]
  end
  SSHD -. "ssh -W, run on the Mac" .-> DN2
```

### Connection

dennet and every den listen on Unix sockets on the Mac. denoise reaches them by running `nc -U <socket>` there, which connects the command's input and output to the socket. All of these commands share one SSH connection to that Mac. sshd allows 10 of them at a time by default (`MaxSessions`): one for everything denoise asks dennet, one for each terminal it keeps open, and one for each of two panels. A web page from the Mac takes up to three.

The last 7 terminals you looked at stay connected, on whichever machine they are, so going back to one is instant. When the Mac refuses to open one more, denoise disconnects the terminal you looked at the longest ago and tries again. That one keeps its last picture, and shows it while it connects again. The last 2 panels stay connected in the same way, and also stay scrolled to where you left them. A minute after you leave the app, denoise disconnects all terminals and panels, because what programs write costs battery and data. The SSH connection itself, and what dennet says about your Spaces, stay.

SSH is the only login. Neither dennet nor den gets a network port.

denoise asks the Mac every 15 seconds whether it is still there, and right away when the phone changes network or the app is opened. When there is no answer within 10 seconds, it connects again, and keeps trying. It isn't faster than that because Tailscale needs a moment when the phone changes network, and the connection survives it. While the app is closed, it asks every 5 minutes and waits 30 seconds.

`cbssh` hangs up the whole connection when a session is cancelled while it opens, which happens when you swipe past a terminal. So denoise always lets it finish, and closes the session after that.

Android stops the connections of apps that are not on screen. A foreground service prevents that, at the cost of a permanent notification and some battery. It starts when denoise connects, and stops when no connection is left. Nothing runs on the Mac for it.

### State, from dennet

- denoise finds dennet's socket by running the same small shell probe that dennet uses for Hosts.
- It speaks the Kubernetes-style HTTP API there, with HTTP/2, so that all requests share one connection. It watches `spaces`, `surfaces`, `dens`, `hosts` and `extensions`. A watch first sends every object there is, then the changes.
- When a watch ends, denoise starts a new one, which sends everything again. Continuing where the old one stopped would save data, but it needs more code and a way out when dennet has forgotten that point.
- An older dennet may not know a resource, such as `extensions`. That list is then empty.
- Objects with a `deletionTimestamp` are hidden, as dense does.
- "Needs you" comes from `status.programStatus` on each Den.
- Nothing is stored on the phone except the connections, the font and its size, the theme, what is folded, the filter, which Spaces you opened and for how long, and the keys. The last tree seen stays on screen while reconnecting, under a line that says it may be old.
- `@today` needs to know which Spaces you worked in. dense writes that in its settings on the Mac, not in dennet. While the filter names a day, denoise reads it on each connected Mac, with `defaults read pub.mkm.dense dense.visits.<day>`, every 30 seconds. It adds the Spaces that were on the phone's own screen for 10 seconds or more. dense doesn't see those.
- New Spaces, tabs and Dens are made with the same requests that dense makes.

### Terminals, from den

denoise connects straight to the socket named in the Den's `status.socket` and speaks den's own protocol: length-prefixed frames, documented in den's `src/proto.zig`. It does not run `den attach`, so it needs no login shell on the Mac.

1. denoise sends `attach` with its size.
2. den sends a `snapshot` that rebuilds the screen and recent scrollback.
3. den then sends live output. denoise sends `input` and `resize`.

Both snapshot and output go into libghostty-vt, the terminal engine dense is built on. It keeps the screen, and denoise draws it. libghostty-vt can also encode keys. It does not draw, so the drawing code is denoise's own.

After a disconnect, denoise attaches again and gets a new snapshot. What you typed while disconnected is not sent later: you saw it go nowhere, and it may not fit any more.

### Terminal size

One den has one size. This matters because a phone is much narrower than a Mac window.

den's rule is: the size stays with the client that you did something at last. So opening a tab on the phone makes the terminal phone-sized on the Mac too, until you use it on the Mac again: type, click it, or move the mouse over it.

denoise uses den's two attach modes:

- **Watch**: watch-only. The Mac's size does not change. denoise shows the terminal at its real width, scaled to fit, and you can zoom and pan.
- **Interact** (default): read-write. The terminal fits the phone.

Leaving a tab changes nothing: it stays attached, and keeps its size. When denoise disconnects it, a minute after you left the app or because too many are open, it says so with a `detach` that keeps the size. Only going back to Watch gives it back. A den from before that `detach` gives the size back in both cases. When you come back and someone else has set the size meanwhile, denoise attaches again to take it.

**den tells its clients the size.** It sends `cols` and `rows` in its `event` frame, after the snapshot and on every change. A watch-only client can't know how wide to draw without it. A typing client needs it too, for when the Mac takes the size back. Dens that were started before den did this don't send it. For those, denoise asks the tty of den's program every second, with `stty size`, while you look at the terminal. When it changed, what came in the meantime was drawn for another size, so denoise connects again to get a good picture.

### What's New

"What's New", in the menu, shows the features and fixes that came since you last opened that page. The first time, it shows all of them. The build makes the list from the commits whose first line starts with `feat:` or `fix:`, so there is no changelog to keep. denoise remembers which commits it showed, because merging can put an older commit after a newer one.

### Themes

Settings, in the menu, lets you choose the theme. It counts at once, and also for terminals.

- **Dark** (default): Material's dark colors, and libghostty's own colors in terminals.
- **Acme**: the same terminal colors as dense on the Mac, from the ghostty theme file in mkmik's dotfiles. The rest of the app uses those too, with the pale blue of an Acme tag for menus and cards.

den's snapshots leave out the default colors and the palette, so the phone doesn't have to look like the Mac. Colors that a program chooses itself, outside the 16 of the palette, are the same in both themes. A new theme is one more entry in `Theme.kt`.

### Panels and web pages

- **Panels** are drawn by an Extension, such as dowt. denoise connects to the Extension's socket and speaks the same A2UI messages as dense. It knows all components of A2UI's basic catalog and dense's own, and says so where it meets another. Pictures, sound and video are a button that opens them. Commands that only make sense in dense's window don't work. When an Extension asks to show a Space or a tab within a minute after you tapped something in its panel, denoise goes there, as dense does. That is how dowt takes you to the worktree it just made.
- **Web tabs** open in Android's own web view. A public page loads straight from the phone. A page on the Mac's `localhost`, or a file there, is fetched through SSH. That only works for reading: forms and WebSockets don't work, because Android doesn't let an app see what a page sends. Opening a port on the phone would solve it, but any other app on the phone could use that port too.

### Dictation

There are three speech models to choose from. Two are NVIDIA's: Parakeet TDT 0.6B v2, which only knows English, and v3, which knows 25 European languages but is less good at English. The third is Ribbon 1 by OpenWhispr, which is Parakeet v3 trained further on spoken code, commands and technical names. denoise starts with Ribbon. sherpa-onnx runs them on the phone.

- Ribbon comes from Hugging Face, and both Parakeets from sherpa-onnx's releases on GitHub. denoise checks the SHA-256 before using a model. The addresses on GitHub have no version. If they change a file there, downloading it fails until denoise knows the new checksum.
- A model of the same kind, a NeMo transducer in a `.tar.bz2`, needs only another entry in `Speech`. Other kinds need code.
- The model is loaded while you speak and freed after each dictation, because Ribbon takes almost 2 GB of memory. The archives of Parakeet have settings and a separate file of weights for using much less.
- It can't listen along: it only writes down sound that is complete. So denoise gives it the current phrase again and again, at most twice a second, and shows the result. A slow phone shows it less often.
- It needs more time and memory the longer the sound is. So a phrase has at most 15 seconds, and denoise cuts it where it is quiet.
- A phrase that is part of the message is never written again, so your corrections stay. The price is that the model doesn't know the earlier phrases. It may end a sentence where you only paused.
- Ribbon is under the AGPL, and denoise under the MIT license. So the app doesn't contain it: the phone downloads it. Parakeet is under CC BY 4.0. The phone downloads it, too, because it is big.

### Alerts

denoise makes them itself, from what dennet says over the connection it keeps open. So there are none while it is not connected.

**Later:** send them through Google's push service instead. Then they arrive without a connection, but something on the Mac has to send them.

### Other machines

There are two ways to reach one. A connection goes straight there, and needs the phone's key on it. A Host is a machine that the dennet you are connected to knows, and goes through there, as in dense. A machine that is both shows up twice.

For Hosts:

- **State** needs nothing new. dennet forwards requests for a Host's namespace.
- **Terminals** can't go through dennet yet: forwarding attach is still on its to-do list. Until then, denoise asks the Mac to run `ssh -W <den socket> <spec.ssh>`. This uses the Mac's own SSH config and keys, so aliases in `spec.ssh` work and the phone's key is only needed on the Mac. Panels and web tabs go the same way.

## Security

The phone's key opens a shell on your Mac. Whoever can use it can do anything you can do there.

- The keys are made in the Android Keystore and can't be copied off the phone.
- By default a key works without asking. Then the phone's screen lock is what protects your machines: whoever has the phone unlocked can open a shell on them. A connection that stays open in the background makes that so anyway, whatever the key does. In return, denoise connects again by itself, also while the phone is locked in your pocket.
- You can make a key that asks for your fingerprint or screen lock. Android fixes that when it makes the key. An unlock lasts 60 seconds, and unlocking the phone counts, too. A connection that drops later stays down until the next unlock. The notification says so. denoise only asks when something answers at the machine's address. Otherwise one that is switched off would make it ask again and again.
- A new key gets the options of the old one's line in `authorized_keys`, such as `from="…"`, so moving to it never allows more than before.
- To sshd, asking about a key that it doesn't know is a failed login, and newer versions turn away whoever has a few of those. So denoise looks in the file first, and doesn't repeat a question by itself within a minute.
- The microphone is only on while the box says "Listening…". The sound is never saved, and doesn't leave the phone.
- Host keys are checked, as described above.
- Terminal output is untrusted. A link opens only after a tap and a question that shows the whole address, and only if it is a web or mail address. Programs can't read the clipboard.
- A web page from the internet can't reach the Mac through denoise. Only a tab whose page is on the Mac can.
- Losing the phone means deleting one line from `authorized_keys`, and removing the phone from Tailscale.

## Technology

| part | choice | why |
|---|---|---|
| App | Kotlin and Jetpack Compose | Native, and the normal way to write Android apps |
| Terminal | libghostty-vt through JNI | Same engine as dense. Its build already has Android support, and other Android apps use it |
| SSH | ConnectBot's `cbssh` | Kotlin, active, Apache 2.0. See the gap below |
| HTTP | OkHttp over an SSH channel | It accepts custom sockets, and speaks HTTP/2 without TLS, as dennet does |
| Web tabs | Android's WebView | It is there already |
| Dictation | Ribbon 1 or Parakeet, with sherpa-onnx | Run on the phone. Ribbon knows technical words |
| Build | GitHub Actions makes the APK | No Android SDK needed on the Mac, as in `android-speech-lab` |

**Android version:** 17 (API 37) or later. Nothing older is supported, so there is no compatibility code. Android 17 asks the user before an app may connect to the local Wi-Fi network. Its documentation says VPNs such as Tailscale are exempt. denoise offers to ask for that permission when it can't reach the Mac.

**Gap in `cbssh`:** its message definitions include OpenSSH's Unix socket channels (`direct-streamlocal@openssh.com`), but its public API opens only TCP ones. Those channels would not count against `MaxSessions`, and would not need `nc`. With everything for dennet on one connection, the limit is no problem in practice. Use them once `cbssh` can.

## Milestones

**M0: prove the risky parts.** Done. An APK that connects over Tailscale, lists Spaces, and draws one den's snapshot with libghostty-vt.

**M1: read.** Built. Setup screen, key, Space tree with live updates, "Needs you", and watch-only terminals with scrollback. Includes the den size change. *Done when you can tell from the phone which agent is waiting, and why.*

**M2: type.** Built. Read-write attach, key row, text box, resize, automatic reconnect. *Done when you can answer an agent and see it continue. This is version 1.*

**M3: other machines.** Built. Hosts, through `ssh -W` on the Mac. *Done when a Host's terminal opens on the phone.*

**After that.** Built: new tabs and new Spaces, alerts, Extension panels, web tabs, dictation, copying text from a terminal, themes, several connections, several SSH keys, the quick switch and the filter.

"Built" means that the code is there and tested without a phone. It becomes "Done" when it has worked on a real phone.

**Later, if needed:** forms and WebSockets in web tabs from the Mac. See "Panels and web pages" for what is in the way.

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

1. **Is "Reading" the right default?** It protects the Mac's layout, but wide terminals are small on a phone. Using it will show.
