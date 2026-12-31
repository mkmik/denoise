# What is missing in terminals

dense is built on Ghostty, and shows everything that Ghostty can. denoise uses only
the part of it that keeps the screen, libghostty-vt. The drawing, and what goes on
around it, denoise does itself. This page lists what dense does and denoise doesn't, yet.

When you close a gap, take it off the list.

## Images

denoise shows images that programs send with the
[Kitty graphics protocol](https://sw.kovidgoyal.net/kitty/graphics-protocol/).
These parts are missing:

| missing | what you see | where to fix it |
|---|---|---|
| The size of a cell on the phone, in pixels | Programs don't know it, and go by the one on the Mac, or guess. Thin lines can look a bit thick or blurred, and an image can get another size than meant. | den and denoise: den keeps one size and one set of colors for all who look. It has to keep one for each, before denoise can send its own. |
| Images above the screen, or behind a full-screen program, after connecting again | They are gone when you scroll up, or when that program ends | den: its snapshot only has those on the screen |
| PNGs, after connecting again | They are gone until the program draws them anew | den: it can't read PNGs, so it doesn't keep them |
| Images placed with special characters, as in tmux, or relative to others, after connecting again | They are gone until the program draws them anew | den: its snapshot leaves them out |
| Thin lines while you [watch](../use/modes.md) a wide terminal | Some are paler than others, or missing, until you zoom in | denoise: it scales the whole picture down, and Android leaves out pixels |
| Animations | Only one picture of them | denoise: call `ghostty_kitty_graphics_animation_tick` |
| Images behind colored backgrounds | They cover the color | denoise: `vt.c` has to tell which cells have a color of their own |
| Images that a program passes as a file or shared memory | Nothing, when the program doesn't ask first whether that works | den: only the Mac can read them, so den has to pass on what is in them |
| More than 10 MB of pixels on one screen. That is one image of about 1600×1560. | Older images go, and a larger one never shows | den and denoise: both have this limit, and dense has 320 MB. A higher one takes more memory. |

## Drawing

| missing | what denoise does instead |
|---|---|
| The cursor's shape, blinking, and a color that the program chose | Always a block, in the theme's color |
| Curly, double, dotted and dashed underlines, and colored ones | One plain line, in the color of the text |
| Overlines | Nothing |
| Lines and blocks that Ghostty draws itself, so that they join | Takes them from the font, so there can be small gaps |
| Icons from Nerd Fonts | Only shows them if your own font has them |
| Ligatures | Draws each character by itself |
| Waiting while a program draws (mode 2026) | Can show a half-drawn screen for a moment |

## What programs can ask for

| missing | what you notice |
|---|---|
| Writing to the clipboard (OSC 52) | What you copy in tmux, vim or an agent doesn't get to the phone |
| The bell, and notifications (OSC 9 and 777) | Nothing. [Alerts](../use/alerts.md) come from the state of a Space instead. |
| Progress (OSC 9;4) | No progress bar |
| Telling a program that you came or left (mode 1004) | It doesn't know whether you look at it |
| The phone's colors | A program that asks for the background gets the Mac's. This is the same gap in den as the size of a cell. |

## What you can do

| missing | what you can do instead |
|---|---|
| Searching in a terminal | Scroll |
| Selecting text with the finger, also over more than one screen | [Copy from the box](../use/touch.md#copy-text), one screen at a time |
| Jumping from prompt to prompt | Scroll |
