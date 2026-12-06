# 0016: The sound token, with our own modem

Date: 2026-12-05. Status: accepted; built 2026-12-06 (`SoundModem`, `ReedSolomon` in
`:core`). The numbers below are a starting point, to be tuned with the Phase 3 tests on real
phones.

**Context:** Bluetooth passes through walls, so it can reach the room next door. Sound
mostly stays in the room. CLAUDE.md makes a sound token the fallback when Bluetooth bleeds,
and the Test tier needs both.

## Decision

**Our own small modem, in `android/core`**, in plain Kotlin with no native code. Rejected:

- **ggwave** (MIT, proven): C++, so the Android NDK and JNI in the build, and its frames
  are not shaped around our 13 bytes.
- **Google's Nearby Messages**: deprecated, and it needs Google Play services.

What our own modem gives: the whole sound path is testable on a laptop with synthesised
audio, nothing to compile per CPU type, and full control over the frame. The cost: more
work, and its reliability on cheap phones is unknown until the Phase 3 tests.

## Initial design

- **What is sent:** the 13-byte frame of token-spec section 4 (version, short id, window
  low bits, 6-byte sound token), plus 8 Reed–Solomon bytes (GF(256), polynomial 0x11D),
  which repair up to 4 damaged bytes. A damaged tone costs one nibble, so up to 4 wrecked
  tones in different bytes are repaired.
- **Band:** near-ultrasound, **18.0–19.5 kHz**, barely audible to most adults. An
  **audible** setting (about 1.5–4.5 kHz, a soft chirping) for phones or halls where
  near-ultrasound does not carry; the rep switches it on the session card.
- **Tones:** 16 tones, 100 Hz apart, each tone carrying 4 bits. A tone lasts 40 ms plus a
  10 ms gap, faded in and out to avoid clicks. That is about 80 bits a second: a frame
  (8 preamble tones, then 21 bytes as 42 tones) lasts 2.5 seconds, followed by a half-second
  pause, so each 15-second window plays its frame about 5 times.
- **Hearing it:** the student's phone records at 48 kHz (44.1 kHz where that is all it
  has) using the microphone source with the least processing (`UNPROCESSED` where
  supported, else `VOICE_RECOGNITION`). Finding the start: for every position (about every
  2 ms), it measures how much of the energy sits in the expected tone for each of the 8
  preamble symbols; a score above 0.5 (chance is 0.06) marks a candidate. Measuring uses
  running sums of the signal times each tone's rotation, so the whole search is about 16
  multiplications per sample. Each candidate is read tone by tone (the loudest of 16
  wins), repaired with Reed–Solomon, and kept only if the version byte is ours. The
  loudness does not matter, only which tone is loudest. Sample-rate error of up to 0.2 %
  (39 Hz at the top tone, under half the tone spacing) is tolerated.
- **Interfaces:** `SoundOut` (rep's phone) and `SoundIn` (student's phone) in `:core`;
  `AudioTrack` and `AudioRecord` behind them in `:app` (CLAUDE.md: hardware behind
  interfaces).
- **Tests without phones** (`SoundModemTest`, `SoundIoTest`): frames go through synthesised
  rooms: noise louder than the sound, a very quiet speaker, a clock off by ±0.2 %, echoes
  up to 35 ms, clipping, 16-bit samples, 44.1 kHz, steady whistles at a tone's frequency,
  speech-band sounds, four tones wiped out, a frame cut off halfway, two frames in one
  recording, silence and noise (nothing found). A listener keeps only the last 6 seconds
  of sound in memory.

## On the phones

- **Rep:** sound plays from the broadcast service with Bluetooth, while sound is on.
  Android 14+ needs the service to declare media playback too. The app warns when the
  media volume is low. For a big hall, the rep can connect the phone to the hall's
  loudspeakers (cable or Bluetooth speaker); the audible setting may carry better there.
- **Student (as built):** the microphone listens only after the student taps **Listen for
  sound**, for at most a minute or until they tap Stop. It is a separate button, not part of
  Find my class, so the microphone never starts by itself; a Test session reminds the student
  to use it. The sound stays in memory, is never saved or sent, and only the decoded frame
  becomes a proof. Microphone permission is asked at that moment (ADR 0019).

## Risks to measure in the Phase 3 phone tests

- Cheap phones' speakers and microphones may cut off above 17–18 kHz: the audible setting
  is the fallback.
- Some people (often children and young adults) and animals hear near-ultrasound faintly.
- Range in a lecture hall from a phone speaker alone, and how much sound leaks next door.
