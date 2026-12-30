# The ReelSeam Add-On Protocol, version 1

An add-on is an app of its own that does one kind of work for ReelSeam, such as writing down what is said. ReelSeam works without any.
This page is for those who write one. The code is in `addon/`, which both apps contain; `captions/` is the first add-on.

## How they trust each other

- ReelSeam declares the permission `<its ID>.permission.ADD_ON` with the level `signature`. The service of an add-on asks for it, so Android
  lets only an app with the same signing key reach it.
- Each side also compares the signing certificates itself, as another app could have declared the permission first.
- An add-on sees no files, names or addresses. It gets the data that its work needs, and gives back the result. It has no network access.

## How ReelSeam finds an add-on

The add-on exports a service for the action `app.reelseam.addon.ADD_ON`, with this meta-data:

| Name | Meaning |
|---|---|
| `app.reelseam.addon.oldest`, `app.reelseam.addon.newest` | The versions of the protocol that it knows |
| `app.reelseam.addon.capability` | What it can do, such as `captions` |
| `app.reelseam.addon.languages` | For captions: codes of two letters (rarely three), with commas between them |

ReelSeam takes the newest version that both know. If there is none, it says which of the two apps is too old. It does not start the add-on for this.

## A job

ReelSeam binds the service and calls `IAddOn.start(request, input, output, listener)`:

- **request:** JSON with `protocol`, the version in use, and what the capability needs.
- **input, output:** the ends of two pipes. All large data goes through them, never through the calls, which can hold 1 MB at most.
- **listener:** gets `progress(0..1)`, then exactly one of `finished(result)`, where the result is JSON, or `failed(code, message)`. The codes are
  `AddOn.Problem`, and the message is shown to the user.

`cancel(listener)` ends the job of that listener. Nothing more is told about it. An add-on works on one job at a time and answers `Busy` to another.
A job also ends when ReelSeam unbinds or dies.

`AddOnService` does all of this. An add-on only writes `run(request, input, output, job)`.

ReelSeam expects nothing from an add-on. If its process ends, if it cannot be started within 20 s, if it gives no sign of life for 3 minutes, or if its
answer makes no sense, the job ends with a message, and the edit stays as it was.

## Captions

- **request:** `samples`, the number of samples, and `language` if the user has chosen one.
- **input:** one channel of 16-bit samples, little endian, 16,000 a second. The sound of the whole edit as it is heard in one track.
- **output:** UTF-8, a line for each phrase: `{"words":[[from, to, "text"], …]}` with times in milliseconds. A text begins with a space if one
  belongs before it.
- **result:** `language`, unless nobody speaks.

## Changes

A change that older apps can ignore (another name in the request or the result, another capability) keeps the version. Anything else is a new version.
Methods of the interfaces keep their numbers and are never removed.

## To build the captions add-on

    python captions/get.py                 # the engine and its models, about 80 MB, with their hashes checked
    ./gradlew :captions:assembleDebug

For its desktop tests, also run `captions/src/hostTest/run.sh` (in the UCRT64 shell of MSYS2 on Windows), then
`./gradlew :captions:testDebugUnitTest -PrequireHostTests`. `tools/release.py` signs it with the same key as the app.
