# SSH keys

A key lets the phone log in on your Mac. denoise makes the first one when you
open it. For many people, that one is enough.

## Which kind do I want?

| | never asks | asks for your fingerprint |
|---|---|---|
| **When denoise connects** | It just does. | It asks, unless you unlocked the phone in the last minute. |
| **When the connection drops while the phone is locked** | It connects again. | It waits until you unlock the phone. |
| **Someone has your unlocked phone** | They can use your machines. | They need your fingerprint for a new connection. An open one still works. |

The first key never asks. The lock of your phone protects it.

You can't change this later, because Android fixes it when it makes the key. But
you can make another key.

## Make a key

1. Open **Settings** and tap **Make a key**.
2. Give it a name.
3. Choose whether it should ask for your fingerprint.
4. Tap **Make the key**.

![The screen "Make a key", with a name and a switch.](../images/new-key.webp)

## Start using it

The page of a key shows where it works.

![The page of a key. Two machines don't know it yet, and have the button "Add and use".](../images/key.webp)

Tap **Add and use** next to a machine. denoise then:

1. adds the key to that machine, over the connection that is open now
2. tests that the new key works
3. switches to it

If something goes wrong, denoise keeps using the old key.

Some machines keep their keys in another place. denoise then says so. Tap
**Copy**, and add the line there yourself.

## Delete a key

The old key keeps working until you delete it. Open its page and tap **Delete
this key**. denoise offers to delete its line on your machines, too.

You can only delete a key that no connection uses.

## If you lose the phone

1. On each machine, delete the phone's line from `~/.ssh/authorized_keys`. It
   ends with the name of the key. The first key is called `denoise`.
2. If you use Tailscale, remove the phone there.

More about this is in [Security](../how/security.md).
