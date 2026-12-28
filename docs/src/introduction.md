# What denoise is

denoise is an Android app for people who use [dense](https://github.com/mkmik/dense).

In dense, on your Mac, coding agents do long jobs. Sometimes an agent stops,
because it needs an answer from you. When you are not at the Mac, you don't
notice, and the agent waits.

denoise shows you on your phone which agents wait. You can answer them there.

![The first screen. At the top, under "Needs you", two agents wait. Below is the list of all Spaces.](images/spaces.webp)
![A terminal on the phone. An agent asks "Run make test?"](images/terminal.webp)

The first picture shows the start screen. "Needs you" lists what waits for you.
Tap one of them, and you see its terminal, as in the second picture. There you
can type your answer.

## A few words to know

| word | what it means |
|---|---|
| **Space** | A place for one piece of work. It can have other Spaces inside it. |
| **Tab** | Something open in a Space. Most tabs are terminals. |
| **Agent** | A program that writes code for you, such as Claude Code. |
| **dense** | The app on your Mac that shows your Spaces. |
| **[dennet](https://github.com/mkmik/dennet)** | A program on your Mac. It remembers your Spaces and tabs. |
| **[den](https://github.com/mkmik/den)** | A program on your Mac. It keeps one terminal running, also when nobody looks at it. |

dense and denoise show the same Spaces and the same terminals. What you do in
one, you see in the other.

## What you need

- A phone with Android 17 or later.
- A Mac that runs dennet and den. If you use dense, it does.
- A way to reach the Mac from the phone, such as [Tailscale](https://tailscale.com).

You don't have to install anything new on the Mac.

**Next:** [Install it](start/install.md)
