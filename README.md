# denoise

An Android app for your [dense](https://github.com/mkmik/dense) Spaces: see
which agents need you, and answer them, over SSH.

It talks to the same [dennet](https://github.com/mkmik/dennet) and
[den](https://github.com/mkmik/den) that dense does. Nothing else has to run
on your machine.

- The first screen has your Spaces, with what needs you at the top.
- "Go to a Space" at the top jumps to one by name. The filter at the bottom
  works like dense's, with `#tag`, `@today` and `@yesterday`.
- Interact with a terminal at the phone's size, or only watch it at the size it
  has on the Mac. A button under it shows which, and each terminal remembers.
  Settings has the mode that terminals start in.
- Keys that a phone lacks are in a bar under the terminal. You choose which.
- Hold a finger on a terminal to select and copy its text.
- It also shows web tabs and Extension panels, and makes and
  renames tabs and Spaces.
- It connects to several machines at the same time, each with its own part of
  the list. It also reaches the Hosts that their dennets know.
- Tap, drag and scroll in programs that use the mouse, such as htop.
- Choose the terminals' font and text size in Settings, and see them change. It
  comes with Inconsolata, and takes any font file.
- Dictate messages, if you turn that on. What you say stays on the phone.
- "What's New" in the menu shows the features and fixes since you last looked there.
- It has a dark theme, and an Acme one for paper lovers. Choose in Settings.
- It stays connected while you use other apps. A notification says so, and has
  a button to disconnect.
- If you turn on alerts, it tells you when a program needs an answer, also
  while it is closed.

How it works, and why, is in [docs/PRD.md](docs/PRD.md).

## Try it

It needs Android 17 or later, and a Mac with Remote Login (sshd) on.

1. Install the APK from the [latest release](https://github.com/mkmik/denoise/releases/latest)
   by opening it on the phone. To get updates too, install
   [Obtainium](https://github.com/ImranR98/Obtainium) and add
   `https://github.com/mkmik/denoise` there instead.
2. Open denoise. Add the key it shows to `~/.ssh/authorized_keys` on the Mac.
3. Type `user@host`, using the Mac's Tailscale name, and tap Connect.
4. The first time, compare the fingerprint with the Mac's. This prints them:

   ```sh
   for f in /etc/ssh/ssh_host_*_key.pub; do ssh-keygen -lf $f; done
   ```

5. Tap a Space, then swipe between its tabs, or tap their numbers. Tap the
   Space's name to see the tabs' titles. In a terminal, pinch to zoom and
   drag to scroll back.

Tailscale (or another VPN) and the internet work as they are. To connect
directly over your own Wi-Fi network, Android 17 wants your permission.
denoise offers to ask for it when it can't reach the Mac.

## More machines

Settings has a list of connections. Add one the same way as the first. The new
machine needs the line of the phone's key in its `~/.ssh/authorized_keys`, too,
and runs its own dennet.

A connection that you switch off there keeps its settings, but denoise doesn't
connect to it or show its Spaces.

## SSH keys

The phone's key can't leave the phone, and works without asking: the phone's
own screen lock protects it. If you want one that asks for your fingerprint
when denoise connects, make it in Settings, under SSH keys. Its page shows on
which machines it works. "Add and use" adds it to a machine and switches to it.
The old key keeps working until you delete it.

## Staying connected

denoise stays connected until you tap Disconnect, in its notification or in the
menu. This uses some battery.

If the connection drops, denoise connects again by itself. With a key that asks
for your fingerprint, it can't while the phone is locked. Then it does so when
you unlock the phone, or open denoise.

"Alert me when a Space needs me" in the menu shows a notification when a
program needs an answer. That works as long as denoise is connected.

## Dictation

Turn on "Dictate messages" in Settings. denoise then downloads a speech model
of about 500 MB, which needs 1.2 GB of free space while it unpacks. After that, the
box where you write a message has a microphone. Tap it, speak, and tap it
again. Or tap send right away: the message goes as soon as it is written down.

Moving bars show how loud you are. The words appear in grey while you speak,
and can still change. When you pause, they become part of the message. Then you
can correct them, also while you go on speaking.

Only the download needs the internet. The phone writes down what you say by
itself, and sends the sound nowhere. While it does, it needs up to 2 GB of
memory. Turning dictation off deletes the model that it uses.

Under the switch you choose the model. Ribbon 1 knows more technical words.
Parakeet TDT 0.6B v2 only knows English. Parakeet TDT 0.6B v3 knows 25 European
languages, but is less good at English. Each is downloaded when you first choose
it, and stays on the phone when you choose another. So you can go back and forth
to compare them.

## Updates

Every push to `main` publishes a release. All releases are signed with the same
key, so a new one installs over the old one and keeps your settings and SSH key.

To try a PR, get the `denoise-apk` artifact from its CI run. It is signed with
the same key, unless the PR comes from a fork. Android won't install an APK
signed with another key, such as one you built yourself, over a release.
Uninstall the release first. That also deletes the SSH key, so you have to add
the new one to the Mac.

## Build

You need JDK 21, Gradle 9.9, Zig 0.17 and the Android SDK with the NDK version
named in `app/build.gradle.kts`. Set `ANDROID_HOME` to the SDK and
`ANDROID_NDK_HOME` to that NDK.

```sh
gradle testDebugUnitTest assembleRelease
```

## License

MIT. See [LICENSE](LICENSE). Inconsolata, in `app/src/main/res/font`, has the
[SIL Open Font License](app/src/main/assets/inconsolata-license.txt). So does `symbols` there, which has
some characters of Noto Sans Symbols 2, made to fit a terminal's cell
([license](app/src/main/assets/symbols-license.txt)).

Dictation uses [sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) (Apache 2.0).
Its speech models aren't part of denoise: the phone downloads them.
[Ribbon 1](https://huggingface.co/OpenWhispr/ribbon-1) by OpenWhispr is under the
AGPL 3.0. NVIDIA's Parakeet TDT 0.6B [v2](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v2)
and [v3](https://huggingface.co/nvidia/parakeet-tdt-0.6b-v3) are under CC BY 4.0.
