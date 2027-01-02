# Task: Phase 9, first capability: noise removal for speech

After this, each audio track has "Remove noise" from 0 to 100 %. It takes hiss, hum and traffic out of speech, in the preview and in exports.
The roadmap planned an add-on for this. It also asked first whether a model is small enough for the main app. One is (0.3 MB, decision 97), so
there is no add-on, no second app to install, and no cleaned copy of the sound to store.

Build only what this file asks for. Earlier briefs are in git history: Phase 8 is `git show 677431a:BUILD_PROMPT.md`.
Person background removal and caption translation are not part of this task. The user chooses what comes next.

## Rules that must not change

| Subject | Rule |
|---|---|
| Originals | Never changed |
| Copying | An edit without this setting exports as before, without re-encoding. With it, only the sound is converted, and the app says so |
| Undo and projects | One undo step for each change. Projects of all earlier versions open unchanged. A project that uses it has version 7, and older apps say that they are too old |
| Privacy | No network access. Nothing leaves the app |
| License | GPL-3.0-or-later. The model needs a license check, `NOTICE.md` and the license screen |

## Criteria

The limits were set by the implementing agent, not by the user.

1. **Quality:** over recorded pairs of noisy and clean speech, PESQ is at least 0.15 and SI-SDR at least 3 dB better than without it.
2. **Noise and voice:** in the test signal, steady hiss gets at least 15 dB quieter, and the voice changes by less than 3 dB.
3. **Time:** the same number of samples, and the voice moves by at most one sample, at 48, 44.1 and 32 kHz.
4. **Mix:** 1 % is nearly the original, sample by sample; 0 % does nothing at all.
5. **Seeking:** after a seek, the sound is that of playing up to there, within 0.02 of full scale.
6. **Saved:** projects, presets, undo and collected projects keep it.
7. **Size and speed:** at most 0.5 MB more in the app; on the test phone, at most 0.1 s for one second of stereo sound.

## Definition of done

The tests for 2 to 6 and all earlier desktop tests pass, 1 and the size are in `docs/design-decisions.md`, and `docs/phase-9-checks.md` names
what still needs the phone. Until those checks are done, this is not called done.
