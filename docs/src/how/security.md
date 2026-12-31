# Security

**The phone's key opens a shell on your Mac.** Whoever can use it can do anything
there that you can do. This page says what protects it.

## The key

- Android makes the key in its Keystore. Nobody can copy it off the phone, not
  even denoise.
- A normal key works without asking. So the lock of your phone is what protects
  your machines.
- You can make a key that [asks for your fingerprint](../setup/keys.md). But a
  connection that is already open stays open, whatever the key does.

If you lose the phone, [do this](../setup/keys.md#if-you-lose-the-phone).

## The connection

- SSH is the only way in. Neither dennet nor den gets a port on the network.
- denoise remembers the Mac's fingerprint. If it changes, denoise doesn't connect,
  and says why.

## What programs can do

What a program writes in a terminal is not to be trusted. It may come from
anywhere.

- A link only opens after you tap it and say yes. denoise shows the whole address.
  It only opens web and mail addresses.
- Programs can't read the phone's clipboard.
- denoise only sends an [image or a file](../use/images.md) that you choose, paste, or
  insert with the keyboard. It can't see your other photos and files.
- denoise only downloads a file from the Mac after you tap its link and say yes.
  Android asks again before it installs an app.
- A web page from the internet can't reach the Mac through denoise.

## The microphone

It is only on while the box for messages says "Listening…". The sound is never
saved, and doesn't leave the phone.

## Reading aloud

denoise makes the voice for [reading aloud](../use/read-aloud.md) on the phone. The
text is not sent anywhere. It never reads by itself.

## Details about keys that ask

- An unlock lasts 60 seconds. Unlocking the phone counts, too.
- When the connection drops later, it stays down until the next unlock. The
  notification says so.
- denoise only asks for an unlock when something answers at the machine's address.
  Otherwise it would ask again and again for a machine that is switched off.
- "Add and use" gives the new key the same options as the old one in
  `authorized_keys`, such as `from="…"`. So it never allows more than before.
- For sshd, a question about a key that it doesn't know is a failed login. Newer
  versions turn away whoever has a few of those. So denoise looks in the file
  first, and doesn't repeat a question by itself within a minute.
