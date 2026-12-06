# 0016: The sound token, with our own modem

Date: 2026-12-05. Status: accepted (Phase 3 plan). The numbers below are a starting point,
to be tuned with the Phase 3 tests on real phones.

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
  low bits, 6-byte sound token), plus 8 Reed–Solomon bytes, which repair up to 4 damaged
  bytes. Reed–Solomon is written in `:core` (a few hundred lines, tested).
- **Band:** near-ultrasound, **18.0–19.6 kHz**, barely audible to most adults. An
  **audible** setting (about 1.5–4.5 kHz, a soft chirping) for phones or halls where
  near-ultrasound does not carry; the rep switches it on the session card.
- **Tones:** 16 tones, 100 Hz apart, each tone carrying 4 bits. A tone lasts 40 ms plus a
  10 ms gap, faded in and out to avoid clicks. That is about 80 bits a second: a frame
  (rising chirp to sync, then 21 bytes) lasts about 2.4 seconds, so each 15-second window
  plays its frame about 5 times.
- **Hearing it:** the student's phone records at 48 kHz (44.1 kHz where that is all it
  has) using the microphone source with the least processing (`UNPROCESSED` where
  supported, else `VOICE_RECOGNITION`), finds the chirp, measures each tone (Goertzel
  filters), repairs with Reed–Solomon and checks the version byte.
- **Interfaces:** `SoundOut` (rep's phone) and `SoundIn` (student's phone) in `:core`;
  `AudioTrack` and `AudioRecord` behind them in `:app` (CLAUDE.md: hardware behind
  interfaces).
- **Tests without phones:** frames go through synthesised rooms: background noise,
  quietness, a speaker or microphone a little off frequency (±0.2 % sample rate), echoes,
  clipping, and a frame cut off halfway.

## On the phones

- **Rep:** sound plays from the broadcast service with Bluetooth, while sound is on.
  Android 14+ needs the service to declare media playback too. The app warns when the
  media volume is low. For a big hall, the rep can connect the phone to the hall's
  loudspeakers (cable or Bluetooth speaker); the audible setting may carry better there.
- **Student:** the microphone listens only while **Find my class** is searching, at most
  about 20 seconds, and only if the session needs sound or Bluetooth was not heard. The
  sound stays in memory, is never saved or sent, and only the decoded frame becomes a
  proof. Microphone permission is asked at that moment (ADR 0019).

## Risks to measure in the Phase 3 phone tests

- Cheap phones' speakers and microphones may cut off above 17–18 kHz: the audible setting
  is the fallback.
- Some people (often children and young adults) and animals hear near-ultrasound faintly.
- Range in a lecture hall from a phone speaker alone, and how much sound leaks next door.
