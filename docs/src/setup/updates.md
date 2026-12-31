# Updates

There is a new version each time something changes in denoise, so there are many.

- If you installed denoise with **Obtainium**, it tells you about updates.
- If not, download the [latest release](https://github.com/mkmik/denoise/releases/latest)
  and open it.

An update keeps your settings and your SSH key.

## See what is new

On the first screen, tap **⋮**, then **What's New**.

![The page "What's New", with a list of features.](../images/whats-new.webp)

It shows the features and fixes that came since you last opened this page. The
first time, it shows all of them.

## Try a change before it is released

Each pull request on GitHub builds an app, too. Open its CI run, and download
`denoise-apk`.

You can install it over the normal version, and go back later.

An app that an agent built on your Mac is signed with another key, so this doesn't
work for it. You can [download it](../use/files.md), but see below.

> **When Android refuses to install it**
>
> Android only installs an update when it was signed with the same key. A
> version that you built yourself was not, and neither was one from a fork. You
> would have to uninstall denoise first.
>
> That deletes your settings and your SSH key. Afterwards, you have to
> [connect to your Mac](../start/connect.md) again, with a new key.
