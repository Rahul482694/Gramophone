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
- **Test-only audio capture.** `AudioCapture` and `CaptureAudioProcessor` tap the audio chain in
  debug builds only and write a 16-bit mono WAV into the app cache, pulled off the device after the
  run. Each player's stream is placed by its own cursor, so the two players of a crossfade can be
  mixed without piling blocks on top of each other.
- **Loudness normaliser.** `LoudnessNormalizer` and `LoudnessNormalizerAudioProcessor`: a live RMS
  measure (300 ms window) driving a smoothed gain (150 ms attack, 2 s release, +6 dB / -12 dB
  limits), its own "Sound normalisation" row in Audio settings, off by default, separate from
  ReplayGain and placed after it in the chain. Unit tests in `LoudnessNormalizerTest`.
- **Emulator harness.** `InstinctUiTourTest` walks every screen (screenshot plus accessibility tree)
  and drives the new features through their own UI, marking wall clock times so the screen recording
  can be cut into short clips. A baseline job runs the same tour on unmodified upstream and
  `compare-screens.py` diffs the screens; both are green.

## Fixed on the way, worth knowing

- The normaliser did nothing at all: its smoothing coefficient was per sample but applied once per
  window, so the gain never left 1.0. It now walks to the measured target frame by frame.
- Turning crossfade on and playing a track crashed the app: the second player was built on a
  background thread, and an ExoPlayer only accepts calls from the looper it was created on. It is
  built on the main thread now.
- The capture tap and the normaliser both refused the audio format while they were off. The chain is
  built once, when the player is created, so they were dropped for the life of the player and
  turning the switch on later did nothing. Both stay in the chain and pass audio through when off.

## Next

1. Confirm from a green run that the WAVs now carry audio (the capture reported 0 blocks and a file
   of silence before the chain fix).
2. Prove the normaliser from those WAVs: the level step between a quiet and a loud track has to
   shrink with the toggle on, nothing may clip, and the crossfade capture has to show both tones
   present through the overlap with flat loudness and no gap.
3. Cut the clip that shows the normalisation toggle and its effect, and report with the numbers.

## How to run

Push to `instinct/**`. The emulator workflow boots a Pixel 6 (API 34), installs the debug build and
its test APK, runs the tour, records the screen, pulls the screenshots, `result.txt` and the WAVs,
and uploads them as the `fork-screens` artifact. The real music for the acceptance run is downloaded
from the Internet Archive at run time; see `app/src/androidTest/assets/instinct-music/sources.txt`.
