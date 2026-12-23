# denoise

An Android app for your [dense](https://github.com/mkmik/dense) Spaces: see
which agents need you, and answer them, over SSH.

It talks to the same [dennet](https://github.com/mkmik/dennet) and
[den](https://github.com/mkmik/den) that dense does. Nothing else has to run
on your machine.

The plan is in [docs/PRD.md](docs/PRD.md). So far there is only M0: a bare
screen that connects, lists your Spaces and shows one terminal, read-only.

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

5. Tap a terminal. Pinch to zoom. The line at the top shows how long things
   took.

The host must be reached over Tailscale (or another VPN) or the internet.
Android 17 blocks direct connections to your own Wi-Fi network, and denoise
does not ask for that permission yet.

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

MIT. See [LICENSE](LICENSE).
