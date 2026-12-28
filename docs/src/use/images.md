# Send an image

You can show an agent a screenshot or a photo.

1. Tap the **three dots** in the bar.
2. Tap **Image**, and choose one.
3. Wait until "Sending the image…" is gone.
4. Write what you want to say about it, and send that.

Do you have an image on the clipboard? Then tap **Paste** instead. Some keyboards,
such as Gboard, can also insert images, while you type directly into the terminal.

To send several, do this once for each.

You need to be in [Interact](modes.md). Do you send images often? You can
[put the key in the bar](keys.md#choose-the-keys-in-the-bar).

## How it works

denoise copies the image into a new file on the machine where the terminal runs, and
types the path of the file. Claude Code sees that it is an image, and shows
`[Image #1]`. In other programs, you get the path.

- The files are in `/tmp`, in folders that start with `denoise.`. Only you can read
  them. denoise doesn't delete them, because the agent may look at them later.
- PNG, JPEG, GIF and WebP stay as they are, up to 32 MB. Other images, such as HEIC
  photos, become JPEGs.
