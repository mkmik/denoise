# Goals and choices

This page says what denoise is meant to be. It helps to decide what belongs in
it.

The Mac is for focused work. The phone is for getting to the point: your agents
do the work, and denoise puts the ones that need you first. That is where the name
comes from. It has nothing to do with images or audio.

## Goals

1. See all Spaces on the phone, with the same order, labels and dots as in dense.
2. See quickly which Spaces need you, and get a notification if you want one.
3. Open a terminal, read it, scroll back, and type into it.
4. Reach the Spaces of several machines.
5. Install nothing new on the Mac. sshd, dennet and den are enough.
6. Survive bad networks. denoise reconnects by itself, and nothing is lost.

## What it doesn't do

| not this | because |
|---|---|
| A web page instead of an app | It would need an HTTP server on the Mac, with its own login. SSH already solves both. |
| iPhone and tablets | Nothing prevents them, but denoise is not designed for them. |
| Tabs side by side | Tabs that are side by side in dense are separate tabs here. |
| Moving, archiving or deleting Spaces | You do that on the Mac. In denoise you can add and rename. |
| The Play Store | You install denoise as an APK. |
| Android 16 and older | This way, there is no code for old versions. |

## How we know that it works

| what | target |
|---|---|
| Opening the app shows your Spaces | within 3 seconds, on mobile data |
| Opening a terminal shows its screen | within 1 second after that |
| Going from Wi-Fi to mobile data | recovers within 5 seconds, and loses no output |
| Watching a terminal | never changes its size on the Mac |

The times are targets, not measurements.

A test sends recorded den frames through the protocol code. So a change in den's
protocol is noticed without a phone.

## Risks

| what can go wrong | what we do |
|---|---|
| The Mac is asleep, so nothing answers | Say so plainly. Keeping it awake is a setting of the Mac. |
| An update of den breaks denoise, because den's protocol has no version number | Update denoise together with den. Add a version if this happens. |

## Maybe later

- **Alerts without a connection.** They could go through Google's push service.
  But something on the Mac would have to send them.
- **Forms and WebSockets** in web tabs from the Mac.
  [Panels and web pages](../how/panels-and-web.md#why-forms-dont-work-for-pages-on-the-mac)
  says what is in the way.
