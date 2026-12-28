# Connect to your Mac

You do this once. It takes a few minutes, and you need the Mac next to you.

## 1. Let the Mac accept connections

On the Mac, open **System Settings → General → Sharing** and turn on
**Remote Login**.

## 2. Give the Mac the phone's key

Open denoise. It shows this screen:

![The screen "Connect to your Mac", with a field for the address, and the phone's key below it.](../images/connect.webp)

The long line at the bottom is the phone's key. It tells the Mac that this
phone may log in.

Tap **Copy key**, and get the line to your Mac, for example with a message to
yourself. It is not a secret. The secret part never leaves the phone.

On the Mac, add the line to the file `~/.ssh/authorized_keys`:

```sh
mkdir -p ~/.ssh
echo 'PUT THE LINE HERE' >> ~/.ssh/authorized_keys
chmod 700 ~/.ssh
chmod 600 ~/.ssh/authorized_keys
```

## 3. Connect

Back on the phone, type the address of the Mac: your user name there, an `@`,
and the Mac's name. With Tailscale, use the name that Tailscale shows for the
Mac.

```text
you@macbook
```

Tap **Connect**.

## 4. Check that it is your Mac

The first time, denoise shows the Mac's fingerprint. That is a short text that
only your Mac has.

![denoise asks "Is this macbook?" and shows a fingerprint.](../images/trust.webp)

To compare, run this on the Mac:

```sh
for f in /etc/ssh/ssh_host_*_key.pub; do ssh-keygen -lf $f; done
```

If one of the lines has the same text, tap **Yes, trust this key**. denoise
remembers it, and doesn't ask again.

Your Spaces come on screen.

> **Not using Tailscale?** If the Mac is on your own Wi-Fi network, Android
> wants your permission first. denoise then shows the button **Allow the local
> network**. Tap it, and allow it.

Did something go wrong? See [When something doesn't work](../setup/problems.md).

**Next:** [Answer your first agent](first-answer.md)
