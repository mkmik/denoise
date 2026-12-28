# Dictation

This page explains how denoise writes down what you say. How to use it is in
[Dictate a message](../use/dictation.md).

## From sound to text

The speech model can't listen along. It takes a piece of sound that is complete,
and says what it hears. So denoise does this:

1. While you speak, it gives the model the current phrase again and again, at most
   twice a second. The result is the grey text. A slow phone shows it less often.
2. After a pause of 1.5 seconds, the phrase is over. Its text becomes part of the
   message.
3. The next phrase starts.

A phrase is never written again after that, so your corrections stay. The price
is that the model doesn't know what you said before. It may end a sentence where
you only paused.

A long piece of sound needs more time and memory. So if you don't pause, denoise
cuts the phrase after 15 seconds at most, where it is quiet.

denoise never sends a message by itself, because the model makes mistakes.

## The models

| model | from | size |
|---|---|---|
| Ribbon 1 | Hugging Face | 508 MB |
| Parakeet TDT 0.6B v2 | sherpa-onnx's releases on GitHub | 482 MB |
| Parakeet TDT 0.6B v3 | sherpa-onnx's releases on GitHub | 488 MB |

NVIDIA made both Parakeets. OpenWhispr made Ribbon: it is Parakeet v3, trained
further on spoken code, commands and technical names.

[sherpa-onnx](https://github.com/k2-fsa/sherpa-onnx) runs them on the phone.

The models are not part of the app, for two reasons. They are big. And Ribbon is
under the AGPL, while denoise is under the MIT license.

## Memory

Ribbon takes almost 2 GB. So denoise loads the model when you start to speak, and
frees it after each dictation. The Parakeets come with settings and a separate
file of weights for using much less.

## Details for developers

- denoise checks the SHA-256 of a model before it uses it.
- The addresses on GitHub have no version. If the file there changes, the download
  fails until denoise knows the new checksum.
- To add a model of the same kind, add an entry to `Speech` in `Dictation.kt`. The
  kind is a NeMo transducer in a `.tar.bz2`. Other kinds need code.
