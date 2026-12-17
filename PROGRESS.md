# Progress

Working branch: `instinct/crossfade` in Rahul482694/Gramophone, a fork of FoedusProgramme/Gramophone
(upstream branch `beta`). Nothing builds on the machine that edits this: every build and every
emulator run happens in GitHub Actions in this repo, in the `Instinct Debug APK` and
`Instinct Emulator Tests` workflows.

## History note

The branch history was rewritten on 17 December, at his request, to take his email address, his
Pixeldrain account name and storage numbers, and two of his own file names out of every commit that
carried them. Every commit SHA on `instinct/crossfade` changed at that moment: anything pointing at
an older SHA of this branch is pointing at history that no longer exists on the remote. The tree is
otherwise unchanged, and the licence and upstream headers were not touched.

## Resume point

Branch `instinct/crossfade`, tip as pushed. Everything builds in GitHub Actions on this fork:
`Instinct Debug APK` compiles and runs the unit tests, `Instinct Emulator Tests` boots a Pixel 6,
runs the UI tour and uploads the screen recordings, the WAV captures, the screenshots and
`result*.txt` as the run's artifacts. Nothing builds on the machine that edits this repo.

The emulator runner hands the `script:` block to the shell one line at a time, so a multi-line
`if ... fi` in it fails with "end of file unexpected" and takes the whole tour step with it. Any
conditional step there has to be a single line.

The emulator jobs now carry a 40 minute ceiling, because a hung emulator otherwise runs for an
hour on the runner's default.

Where the work stands: Pixeldrain is written and its proof run is in flight (`cloudTour` in
`InstinctUiTourTest`); GoFile is next, and its API does not answer from the editing machine, so its
shape is read from the runner instead. The exact next step is the last line of "Next" below.

## Done and committed

- **Crossfade.** A second player plays the tail of the outgoing track while the incoming one starts,
  with equal-power volume ramps on both. Its own section in Audio settings (toggle plus length).
  Logic in `CrossfadeController` and `CrossfadeEngine`, unit tests in `CrossfadeEngineTest`.
- **File-level exclude.** "Exclude from library" in the song menu, alongside the app's existing
  folder blacklist, and undo from the excluded list. The tour excludes a song, watches it leave the
  library (6 songs to 5), unticks it in the excluded list and watches it come back. It writes the
  file path into the same `folderFilter` set the folder blacklist uses; the reader walks up from
  each file, so a file path in that set excludes exactly that file.
- **Test-only audio capture.** `AudioCapture` and `CaptureAudioProcessor` tap the audio chain in
  debug builds only and write a 16-bit mono WAV into the app cache, pulled off the device after the
  run. Each player's stream is placed by its own cursor, so the two players of a crossfade can be
  mixed without piling blocks on top of each other.
- **Loudness normaliser.** `LoudnessNormalizer` and `LoudnessNormalizerAudioProcessor`: a live RMS
  measure (300 ms window) driving a smoothed gain (150 ms attack, 2 s release, +6 dB / -12 dB
  limits), its own "Sound normalisation" row in Audio settings, off by default, separate from
  ReplayGain and placed after it in the chain. Unit tests in `LoudnessNormalizerTest`.
- **Cloud drives, Pixeldrain.** `CloudDrivesSettingsFragment` adds a "Cloud drives" entry in the
  main settings list. It holds his Pixeldrain API key (in the app's own preferences, never the repo),
  asks the API for the account on save and shows the answer on the row (name, plan, files, used
  space), and opens `CloudFilesActivity`: his audio files on the drive, listed in the library's own
  row layout, which stream straight into the app's player through MediaBrowser, so playback,
  crossfade and the normaliser all work on them unchanged. `PixeldrainClient` (account, file list,
  audio filter, stream URL) has a Robolectric test against recorded responses.
- **Cloud drives, GoFile (client only so far).** `GoFileClient` and `GoFileAccount`, with a
  Robolectric test against the API's shape. GoFile's credential is an account id plus a token: the
  token cannot find its own account (asking by token is refused, and posting an account with the
  token mints a fresh guest), so the settings row has to ask for both. The file list reads the root
  folder and takes each file's own download link, which is what the player streams; `CloudFile` now
  carries that link and the player prefers it over a per-id URL. Not wired into the settings screen
  or the tour yet.
- **Emulator harness.** `InstinctUiTourTest` walks every screen (screenshot plus accessibility tree)
  and drives the new features through their own UI, marking wall clock times so the screen recording
  can be cut into short clips. A baseline job runs the same tour on unmodified upstream and
  `compare-screens.py` diffs the screens; both are green.

## Fixed on the way, worth knowing

- The cloud drives could not reach anything: the app had never asked for the INTERNET permission,
  because a local player never needed it, so every request died before leaving the app. The tour
  said so in the app's own words ("Could not reach Pixeldrain (Permission denied (missing INTERNET
  permission?))"), which is why the tour now prints the screen's text when a check fails.

- A test fixture carried the account holder's real email address and the names of files on his
  drive, which is his data and has no business in a public repo. The fixtures now use invented
  names, an example address and made-up counts. Worth checking any new fixture the same way.

- The normaliser did nothing at all: its smoothing coefficient was per sample but applied once per
  window, so the gain never left 1.0. It now walks to the measured target frame by frame.
- Turning crossfade on and playing a track crashed the app: the second player was built on a
  background thread, and an ExoPlayer only accepts calls from the looper it was created on. It is
  built on the main thread now.
- The capture tap and the normaliser both refused the audio format while they were off. The chain is
  built once, when the player is created, so they were dropped for the life of the player and
  turning the switch on later did nothing. Both stay in the chain and pass audio through when off.

## Cloud drives, where the proof stands

The tour proves the key flow end to end on the emulator: the key typed into its own row, the row
answering with what Pixeldrain says about the account (its name, plan, file count and space used), the file list opening. Two things it has caught, both real:

- no INTERNET permission, so every request died inside the app before it left;
- the file list screen hung ("Gramophone isn't responding") because it bound the playback service
  in the same breath as loading the list. The service now connects on the first tap, and the key is
  read off the main thread. The workflow also pulls the ANR trace if it happens again.

Pixeldrain is finished. Run 50113181926 is green end to end: every cloud check passes, and the
drive's audio measured 26.9 seconds of sound, peak -2.5 dBFS, 25.1 seconds of it above -40 dBFS,
zero clipped samples. Two tracks from his Drive music folder were uploaded to his drive with his
key for this proof and are kept there: "Gramophone test - Rave On - Buddy Holly.flac" (id e1oB3XDy)
and "Gramophone test - Prisoner of Love - Perry Como.flac" (id 1pzWD3UX).

The list screen loads cleanly and says "No music on this account yet", which is the truth: his
Pixeldrain account holds no audio at all. Asked directly, it holds nothing but video, subtitles,
one APK, one JPEG and one NFO. So the last check in the piece, a track playing from the drive, cannot
pass until there is a music file on the drive, and that is waiting on him. The screen and the client
are finished; only the playback proof is blocked.

GoFile is written to the same shape: its own two credentials (account id and token, because a token
cannot find its account), an account row that asks GoFile, and the same file screen opened with a
provider argument. Its file list cannot be proven live yet either, for the same class of reason: it
needs his account id, which the API will not give up from the token alone.

## Proven, from a green run of this build (cc527ea8)

`Instinct Emulator Tests` passes end to end: the fork job records the audio and measures it, the
baseline job runs the same screen tour on unmodified upstream, and the screenshots compare clean.
30 checks pass in the tour and none fail, the file exclude included.

The normaliser, measured on WAVs recorded by the app itself:

- real music, two tracks about 12 LUFS apart: 14.50 dB step with the switch off, 5.05 dB with it on,
  so 9.44 dB of the jump removed; peak -2.7 dBFS, nothing clipped.
- synthetic tones, the fast deterministic case: 27.03 dB off against 18.30 dB on, 8.73 dB removed.

The crossfade capture shows the first track, then the second, with the level within 6.6 dB across
the handover, no silent gap and no clipped samples. It does not yet prove how equal the two tracks
were during the overlap: the two players are mixed into one file by wall clock, which on a loaded
emulator puts their streams a second or two apart. That check is reported, not asserted, until each
player is recorded to its own WAV and aligned by playback position.

## Next

0. Cloud drives, continuing. Pixeldrain: the proof is `cloudTour` (open Cloud drives, type the key
   into its row, the row answers with the account, open the file list, tap a track, it plays from
   the drive), run by the emulator workflow with the key from the repo secret `PIXELDRAIN_KEY`.
   GoFile: its API never answers from the editing machine (DNS resolves, TCP 443 hangs, `gofile.io`
   too) but does from the runner, where `POST /accounts` answers in 0.33s. What the runner has shown
   so far: `GET /accounts` with his token is 404, `/accounts/{token}` and `/accounts/me` are 403,
   `/contents/root` and `/contents/{token}` are 401, so a GoFile token does not by itself name its
   account. The probe now asks whether `POST /accounts` with the token answers with his own account
   (comparing the returned token to the one given, never printing either). If it does, the client can
   discover the account from the token alone; if not, GoFile's credential is an account id plus a
   token and the settings row has to ask for both.
1. The two players' streams are mixed into one capture by wall clock, which the emulator makes
   unreliable; recording each player to its own WAV and aligning them by playback position would
   make the crossfade check stricter than it is today.
2. The next piece is the cloud drives: Pixeldrain and GoFile first, each provider's API called
   directly, no rclone (rclone blocks his free accounts). What that needs:
   - a source tree in the library for a remote provider, next to the local folders;
   - a Media3 DataSource that resolves a remote file id to a stream, so playback and the player's
     buffering work unchanged;
   - credentials kept in the app's own settings (his Pixeldrain API key, his GoFile token), never in
     the repo;
   - the same emulator proof: a screen recording of the provider being added and a track playing
     from it, plus a unit test for the API client against a recorded response.
3. The automatic filter clip in CI still cuts on wall clock marks, which drift here; the delivered
   clip was cut from the recording the run keeps in the artifact.

## How to run

Push to `instinct/**`. The emulator workflow boots a Pixel 6 (API 34), installs the debug build and
its test APK, runs the tour, records the screen, pulls the screenshots, `result.txt` and the WAVs,
and uploads them as the `fork-screens` artifact. The real music for the acceptance run is downloaded
from the Internet Archive at run time; see `app/src/androidTest/assets/instinct-music/sources.txt`.
