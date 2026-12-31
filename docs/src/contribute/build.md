# Build and test

## What you need

- JDK 21
- Gradle 9.9
- Zig 0.17
- the Android SDK, with the NDK version named in `app/build.gradle.kts`

Tell the build where the SDK and the NDK are:

```sh
export ANDROID_HOME=/path/to/the/sdk
export ANDROID_NDK_HOME=$ANDROID_HOME/ndk/<version>
```

## Build

```sh
gradle testDebugUnitTest assembleRelease
```

This runs the tests and builds the app. The app is then in
`app/build/outputs/apk/release`.

The first build takes some minutes, because it also builds libghostty-vt.

Your app is signed with your own key. So Android won't install it over a released
one. See [Updates](../setup/updates.md).

## Test

The tests run on the computer. They need no phone.

To run just one:

```sh
gradle testDebugUnitTest --tests '*MacTest.noticesADrop'
```

`MacTest` starts a real sshd and connects to it. Without `/usr/sbin/sshd`, it is
skipped.

The tests must work on both macOS and Linux. CI only runs them on Linux, so try
them on macOS if you have it. [AGENTS.md](https://github.com/mkmik/denoise/blob/main/AGENTS.md)
says what to look out for.

One check needs Android: whether images and lines get on the screen of a terminal. CI doesn't run
it. With an emulator connected, or a phone that doesn't have denoise yet:

```sh
gradle installDebug installDebugAndroidTest
adb shell am instrument -w pub.mkm.denoise.test/pub.mkm.denoise.ImagesCheck
```

It says `OK`, or what is wrong.

## Release

Each push to `main` publishes a release. CI builds the app, signs it, and puts it on
GitHub. There is nothing else to do.

The app's page "What's New" is made from the commit messages. It shows each commit
that starts with `feat:` or `fix:`, so write those for the people who use the app.
[AGENTS.md](https://github.com/mkmik/denoise/blob/main/AGENTS.md#commit-messages-are-the-changelog)
says how.

The build reads them with `git log`. So it needs a clone with the whole history,
or some are missing.

CI also builds each pull request. The app is in its `denoise-apk` artifact.

## These docs

They are in `docs/`, and made with [mdBook](https://rust-lang.github.io/mdBook/).
To see them while you write:

```sh
mdbook serve docs --open
```

A push to `main` that changes them publishes them, too.

When you change what denoise does, change the docs in the same pull request.

When you write:

- Use short sentences and simple words.
- Start with what the reader wants to do. Put details at the end of the page, or
  under "How it works".
- Take screenshots with made-up Spaces, not with your own.
