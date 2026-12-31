# Send an image or a file

You can show an agent a screenshot, a photo, or any other file.

1. Open the [box for messages](messages.md).
2. Tap the **plus** next to it.
3. Tap **Paste image** for the image on the clipboard, **Image** for a photo or a
   screenshot, or **File** for anything else.
4. Wait until "Sending the file…" is gone.
5. Write what you want to say about it, and send that.

You can also hold your finger on the box and tap **Paste**, or insert an image with
the keyboard, if yours can do that. Gboard only offers an image for a short time after
you copied it. The plus is always there.

Do you type directly into the terminal? Then tap the **three dots** in the bar, and
**Paste**, **Image** or **File**.

To send several, do this once for each.

You need to be in [Interact](modes.md). Do you send files often? You can
[put the keys in the bar](keys.md#choose-the-keys-in-the-bar).

## How it works

denoise copies it into a new file on the machine where the terminal runs, and
types the path of the file. When it is an image, Claude Code shows `[Image #1]`.
Otherwise, you get the path.

- The files are in `/tmp`, in folders that start with `denoise.`. Only you can read
  them. denoise doesn't delete them, because the agent may look at them later.
- Files can have up to 32 MB. They stay as they are, but images such as HEIC photos
  become JPEGs, because agents can't read them otherwise.
- Files keep their names, but spaces and special characters become `_`. Images are
  called `image`.
