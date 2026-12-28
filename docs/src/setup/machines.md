# More machines

denoise can connect to several machines at the same time. Each one has its own
part of the list. "Needs you" at the top has what waits on all of them.

![The first screen with two machines, "macbook" and "workstation".](../images/machines.webp)

## Add a machine

The new machine must run dennet and den, and accept SSH connections.

1. Open **Settings** and tap **Add a connection**.
2. Go on as you did [the first time](../start/connect.md). The new machine needs
   the phone's key in its own `~/.ssh/authorized_keys`.

You can give it a name. Without one, denoise uses the name in the address.

## Switch one off

![The settings, with a switch for each connection.](../images/settings.webp)

Each connection has a switch. If you turn it off, denoise doesn't connect to that
machine and doesn't show its Spaces. It remembers the address, so you can turn it
on again.

To remove a connection, tap it, then **Remove this connection**. This changes
nothing on the machine.

## Machines that your Mac knows

dennet on your Mac can know other machines. They are called **Hosts**. denoise
shows them without any setup, because it reaches them through your Mac. They
don't need the phone's key.

So if dense on your Mac already shows a machine, you don't have to add it here.
If you add it anyway, you see it twice.
