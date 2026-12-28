# Instructions for agents

## Scripts and tests must work on both macOS and Linux

People run the tests on macOS. CI runs them only on Linux, to stay fast. So CI
does not notice when something breaks on macOS.

This is about scripts, and about commands that tests start:

- Use only options that both systems have. The same command can take other
  options on each: `script`, `nc`, `sed -i`, `stat`, `date` and `readlink` do.
- Don't use `/proc`. macOS doesn't have it.
- If there is no common way, check which system it is, and handle both.
- Run the tests on the system you have. If you couldn't try the other one, say so.

How to build and run the tests is in [docs/src/contribute/build.md](docs/src/contribute/build.md).

## Commit messages are the changelog

The app's page "What's New" shows every commit that starts with `feat:` or `fix:`.
There is no other changelog. So write those for the people who use the app:

- The first line says what is new or fixed, in plain words.
- The body, if any, says what they notice and how to use it. Keep it short.
- For what users don't notice, start with `refactor:`, `docs:`, `test:`, `ci:` or `chore:`.
  That includes fixes to something that isn't on `main` yet.
