# Panels and web pages

## Panels

An Extension is a program that adds a panel to dense, such as
[dowt](https://github.com/mkmik/dowt). It doesn't draw the panel. It only says
what is in it: a text here, a button there. It says this in a language called
[A2UI](https://a2ui.org). dense draws it on the Mac, and denoise on the phone.

denoise connects to the Extension's socket, as it does for
[dennet](connection.md).

It knows all parts of A2UI's basic catalog, and dense's own. If an Extension uses
another one, denoise says so in its place.

An Extension can ask to show a Space or a tab. denoise goes there if you tapped
something in the panel within the last minute. That is how dowt takes you to the
worktree that it just made.

## Web pages

Web tabs use Android's own web view.

| the page is | how it gets to the phone |
|---|---|
| on the internet | The phone loads it directly. |
| on the Mac's `localhost`, or a file there | denoise fetches it through SSH. |

### Why forms don't work for pages on the Mac

denoise catches each request of the page, and fetches the answer from the Mac.
But Android doesn't show an app what a page *sends*. So denoise can only read.
Forms and WebSockets don't work.

There is another way: denoise could open a port on the phone, and pass
everything on. But then any other app on the phone could use that port, too, and
reach your Mac.

### What a page can reach

Only a tab whose page is on the Mac can reach the Mac through denoise. A page from
the internet can't. A tab that shows a file can only read files in the same folder
and below.
