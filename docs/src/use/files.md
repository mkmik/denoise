# Download a file

An agent made a file on your Mac, such as an app or a PDF? You can get it on your
phone.

1. Tap the link to the file in the terminal.
2. denoise shows the whole address. Tap **Download**.
3. Tap **Open** when it is done.

If the file is an app (an APK), Android asks whether to install it. The first time,
you have to allow denoise to install apps.

The file is in the phone's **Downloads**, so you also find it there later.

## Get a link from your agent

Only links work. A plain path, such as `/tmp/app.apk`, is just text: a tap on it goes
to the program in the terminal, like any other tap.

Claude Code shows a link when the agent writes one in Markdown. Agents often write
a plain path instead, so tell them what you want. For example, put this in your
`CLAUDE.md`:

```markdown
When you give me a file, write its path as a Markdown link with the full path:
[app.apk](file:///Users/me/project/app.apk)
```

Other programs can print a link, too. An address that starts with `file:///` is enough,
if it has no spaces.

Folders don't work. Ask the agent to zip them.

## How it works

The file comes through the SSH connection that is already open. If the terminal
runs on another machine, it comes from there. You can use another app
meanwhile. If the connection drops, start again.
