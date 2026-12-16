# Progress

Working branch: `instinct/crossfade` in Rahul482694/Gramophone, a fork of FoedusProgramme/Gramophone
(upstream branch `beta`). Nothing builds on the machine that edits this: every build and every
emulator run happens in GitHub Actions in this repo, in the `Instinct Debug APK` and
`Instinct Emulator Tests` workflows.

## Done and committed

- **Crossfade.** A second player plays the tail of the outgoing track while the incoming one starts,
  with equal-power volume ramps on both. Its own section in Audio settings (toggle plus length).
  Logic in `CrossfadeController` and `CrossfadeEngine`, unit tests in `CrossfadeEngineTest`.
- **File-level exclude.** "Exclude from library" in the song menu, alongside the app's existing
  folder blacklist, and undo from the excluded list.
- **Test-only audio capture.** `AudioCapture` and `CaptureAudioProcessor` sit at the end of the audio
  chain in debug builds only and write a 16-bit mono WAV into the app cache, which is pulled off the
  device after the run. Both players of a crossfade are mixed by arrival time.
- **Loudness normaliser.** `LoudnessNormalizer` and `LoudnessNormalizerAudioProcessor`: a live RMS
  measure (300 ms window) driving a smoothed gain (150 ms attack, 2 s release, +6 dB / -12 dB
  limits), its own "Sound normalisation" row in Audio settings, off by default, separate from
  ReplayGain and placed after it in the chain. The gain walks towards the measured target frame by
  frame, so there is no step at a window boundary. Unit tests in `LoudnessNormalizerTest`.
- **Emulator harness.** `InstinctUiTourTest` walks every screen (screenshot plus accessibility tree)
  and drives the new features through their own UI, writing wall clock marks so the screen
  recording can be cut into short clips. A baseline job runs the same tour on unmodified upstream
  and `compare-screens.py` diffs the screens.

## Next

1. Get the emulator workflow green end to end. The last run failed on the baseline trim (it cut the
   companion object the screen tour needs) and on the WAV pull loop (a multi line `for` in a script
   where every line is its own shell).
2. Prove the normaliser from the captured WAVs: the level step between a quiet and a loud track has
   to shrink with the toggle on, and the capture must not clip. Two WAVs are recorded per case, with
   the toggle off and on, and `analyze-capture.py normalisation` fails the run when the step does not
   shrink by at least 3 dB.
3. Acceptance run on real music from his Drive music folder; synthetic tones stay for the fast
   deterministic cases only. The emulator job fetches the two tracks (Little Joe - The Spaniels,
   about -22 LUFS, and I Wonder Why - Dion & The Belmonts, about -11 LUFS) from urls held in the
   `INSTINCT_MUSIC_QUIET_URL` / `INSTINCT_MUSIC_LOUD_URL` repo secrets, cuts the excerpts on the
   runner, pushes them to the emulator and throws them away with the job. No music is committed
   here, and the test skips when the urls are absent.

## How to run

Push to `instinct/**`. The emulator workflow boots a Pixel 6 (API 34), installs the debug build and
its test APK, runs the tour, records the screen, pulls the screenshots, `result.txt` and the WAVs,
and uploads them as the `fork-screens` artifact.
