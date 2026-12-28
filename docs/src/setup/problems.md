# When something doesn't work

Look for the message that you see. If you don't see one, tap the connection in
**Settings**. Its page says what is wrong.

## I can't connect

**"Can't reach …" or "… doesn't answer"**

- Is the Mac awake? A Mac that sleeps doesn't answer.
- Is Tailscale on, on both the phone and the Mac?
- Is **Remote Login** on? It is in System Settings, under General → Sharing.
- Is the Mac on your own Wi-Fi, and you don't use Tailscale? Then tap **Allow the
  local network** on the connection's page.

**"The Mac refused this phone's key"**

The Mac doesn't know the key, or the user name is wrong.

- Is the whole key in `~/.ssh/authorized_keys`, on one line?
- Is it in the home folder of the user in the address?
- May only you write to the file? Run `chmod 600 ~/.ssh/authorized_keys`.

**"dennet is not running on the Mac"**

The connection works, but dennet doesn't run there. Start it on the Mac:

```sh
dennet server run
```

**"Its host key changed"**

The machine at this address has another fingerprint than before. That is normal
if you installed it anew. If you didn't, something else may pretend to be your
Mac.

Tap the connection, then **Look at the new host key**. Only trust it if it is
[the one of your Mac](../start/connect.md#4-check-that-it-is-your-mac).

**"Its SSH key is gone"**

Tap the connection, and choose another key.

## A terminal is strange

**"This terminal is in use on another screen"**

Someone used it on the Mac, so it has the Mac's size. Tap it to get it back.

**I can't type**

- Look at the button on the left of the bar. If it is an eye, you only watch. Tap
  it.
- Tap the keyboard button on the right to open the keyboard.

**The text is very small**

You are [watching](../use/modes.md). Pinch to zoom, or tap the eye.

**On the Mac, the terminal is narrow**

It still has the size of the phone. Click it on the Mac.

**"This terminal is not running"**

The program there ended. You can still make a new terminal in the menu **⋮**.

## I get no alerts

- Is the notification "Connected to …" there? Alerts only work while denoise is
  connected.
- Did you [turn alerts on](../use/alerts.md)?
- Does Android let denoise show notifications? That is in Android's settings.

## None of this helps

[Open an issue on GitHub](https://github.com/mkmik/denoise/issues). Say what you
did, and what denoise shows.
