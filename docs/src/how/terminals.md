# Terminals

## How a terminal gets on the phone

denoise talks to the den directly, in den's own protocol. That is described in
den's `src/proto.zig`.

1. denoise says "attach", and how large its screen is.
2. den sends a snapshot. That is the screen as it is now, and the recent lines
   above it.
3. After that, den sends everything the program writes. denoise sends what you
   type.

What den sends goes into libghostty-vt. This is the terminal engine that dense is
built on, too. It works out what is on the screen, and denoise draws it.

After a disconnect, denoise attaches again and gets a new snapshot. What you
typed in the meantime is not sent later. You saw that nothing happened, and it
may not fit any more.

## One terminal, one size

A terminal has one size, also when two people look at it. This matters, because a
phone is much narrower than a window on a Mac.

den's rule is: **the size belongs to whoever did something last.** So when you
open a terminal on the phone, it gets narrow on the Mac, too. When you type,
click or move the mouse over it on the Mac, it gets wide again.

den has two ways to attach, and denoise has a mode for each:

| mode | how it attaches | the size |
|---|---|---|
| **Interact** | read and write | the phone's |
| **Watch** | read only | stays as it was, and denoise scales the picture |

Here is what happens to the size:

| you do this | the terminal |
|---|---|
| go to another tab | keeps the phone's size, and stays attached |
| leave the app for more than a minute | keeps the phone's size, but is detached |
| come back | takes the phone's size again, if someone else took it |
| switch to Watch | gives the size back |

So when you leave for a moment and come back, nothing is drawn anew.

When someone uses the terminal on the Mac while you look at it, denoise shows it
in the Mac's size and says so. A tap or a key gets it back.

## Drawing and typing

- The bar under the terminal always has the same height. The box for messages
  grows over the terminal, not under it. So neither changes the size.
- The keyboard does change the size. When you come back to denoise, it waits for
  the keyboard to open again before it tells den a size. Otherwise the program
  would draw everything twice.
- When something covers the cursor, the picture moves up just as far as needed.
- Images that a program sends are kept by libghostty-vt, too. denoise draws them under or
  over the text, as the program wants. Some things
  [are still missing](../contribute/gaps.md#images).
- The cursor looks and blinks as in Ghostty: a block, or the shape and color that the program
  asks for. While you only watch, it is an empty box, as in a window that you don't type in.
- The lines and blocks that make boxes and bars, like `─`, `╭` and `█`, don't come from the
  font. denoise draws them the same way as Ghostty: they join, and are as thin as an underline.
  `LinesTest` compares them with Ghostty's own test pictures.

## Details for developers

- denoise doesn't run `den attach`, so it needs no login shell on the Mac.
- den sends `cols` and `rows` in its `event` frame, after the snapshot and on
  every change. A client that only watches needs that to know how wide to draw.
- In Interact, denoise also tells den its colors and how many pixels a cell has, in
  a `display` frame. Programs hear about those of whoever did something last, as
  with the size. So a thin line that a program draws for the phone is thin there,
  and on the Mac nothing changes.
- Dens that were started before that ignore this frame. They also leave out the
  images above the screen when denoise attaches again. `den upgrade` helps.
- Dens that were started before den sent the size don't send it. For those, denoise
  runs `stty size` on the terminal of den's program every second, while you look
  at it. When the size changed, denoise attaches again, because what came in the
  meantime was drawn for another size.
- For keys that you type straight into the terminal, denoise tells the keyboard
  that this is normal text without suggestions. Not `TYPE_NULL`: Gboard takes that
  for a visible password, and adds a row of numbers. With normal text, keyboards may
  hold a word back until it is finished. So denoise sends each letter as soon as the
  keyboard shows it, and sends Backspace when the keyboard changes the word. For the
  row of numbers, denoise says that the field is a visible password.
- "What's New" remembers the commits that it showed, not a date. Merging can put
  an older commit after a newer one.
- When denoise detaches, it sends a `detach` that keeps the size. A den from
  before that gives the size back in this case.
- Snapshots leave out the default colors and the palette. So the phone can have
  its own [theme](../setup/looks.md#choose-the-colors). Colors that a program
  chooses itself, outside the 16 of the palette, are the same in all themes.
- **Dark** uses libghostty's own colors. **Acme** uses the same as dense, from the
  ghostty theme in mkmik's dotfiles. A new theme is one more entry in `Theme.kt`.
