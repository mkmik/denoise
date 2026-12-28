# The connection

## How denoise reaches dennet and the dens

dennet and each den wait for connections on a Unix socket. That is a file on the
Mac that programs use to talk to each other. A phone can't open it from outside.

So denoise logs in over SSH and runs this on the Mac:

```sh
nc -U <socket>
```

`nc` passes everything on between denoise and the socket. This is why nothing
new has to be installed on the Mac.

To find dennet's socket, denoise runs the same small shell command that dennet
uses for Hosts.

## How many at a time

All these commands share one SSH connection. By default, sshd allows 10 of them
together (`MaxSessions`). denoise uses them like this:

| for | how many |
|---|---|
| everything it asks dennet | 1 |
| each terminal that stays connected | 1, for up to 7 terminals |
| each panel that stays connected | 1, for up to 2 panels |
| a web page from the Mac | up to 3 |

The last 7 terminals you looked at stay connected, on whichever machine they
are. So going back to one is instant. The last 2 panels stay connected, too, and
stay scrolled to where you left them.

When the Mac refuses to open one more, denoise disconnects the terminal that you
looked at the longest ago, and tries again. That one keeps its last picture, and
shows it while it connects again.

## Noticing that it is gone

A dead network says nothing. So denoise asks the Mac now and then whether it is
still there:

| when | how often | waits for an answer |
|---|---|---|
| denoise is on screen | every 15 seconds | 10 seconds |
| denoise is in the background | every 5 minutes | 30 seconds |

It also asks right away when the phone changes network, or when you open the app.

Without an answer, it connects again, and keeps trying. It doesn't give up
faster, because Tailscale needs a moment when the phone changes network, and the
connection survives that.

## In the background

Android stops the connections of apps that are not on screen. A *foreground
service* prevents that. Android then insists on the notification that you see
all the time.

The service starts when denoise connects, and stops when no connection is left.

One minute after you leave the app, denoise disconnects all terminals and
panels. What programs write there costs battery and data. The SSH connection
stays, and so does what dennet says about your Spaces. This is enough for
[alerts](../use/alerts.md).

## Hosts

A Host is a machine that the dennet on your Mac knows. There are two paths to it:

- **For its Spaces**, denoise asks your Mac's dennet, which passes the question
  on.
- **For its terminals, panels and web tabs**, dennet can't do that yet. So
  denoise asks the Mac to run `ssh -W <socket> <host>`.

The second one uses the Mac's own SSH settings and keys. So short names from its
`~/.ssh/config` work, and the Host doesn't need the phone's key.

## Details for developers

- `cbssh` hangs up the whole connection when a session is cancelled while it
  opens. That happens when you swipe past a terminal. So denoise always lets it
  finish, and closes the session after that.
- OpenSSH can connect to a Unix socket directly, without `nc`
  (`direct-streamlocal@openssh.com`). Those channels would not count against
  `MaxSessions`. `cbssh` knows the messages, but its public API only opens TCP
  channels. denoise should use them once it can.
