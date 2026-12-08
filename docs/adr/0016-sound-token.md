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
- **Band:** near-ultrasound, **17.0–18.5 kHz** (see the change below), faint or silent to
  most adults. An
  **audible** setting (about 1.5–4.5 kHz, a soft chirping) for phones or halls where
  near-ultrasound does not carry; the rep switches it on the session card.
- **Tones:** 16 tones, 100 Hz apart, each tone carrying 4 bits. A tone lasts 80 ms plus a
  20 ms gap, faded in and out to avoid clicks, and is measured as two 40 ms halves whose
  energies are added. That is about 40 bits a second: a frame (8 preamble tones, then 21
  bytes as 42 tones) lasts 5 seconds, followed by a half-second pause, so each 15-second
  window plays its frame about 3 times. Played at 0.95 of full scale.
- **Hearing it:** the student's phone records at 48 kHz (44.1 kHz where that is all it
  has) using the microphone source with the least processing (`UNPROCESSED` where
  supported, else `VOICE_RECOGNITION`). Finding the start: for every position (about every
  2 ms), it measures how much of the energy sits in the expected tone for each of the 8
  preamble symbols; a score above 0.5 (chance is 0.06) marks a candidate. Measuring uses
  running sums of the signal times each tone's rotation, so the whole search is about 16
  multiplications per sample. Each candidate is read tone by tone (the loudest of 16
  wins), repaired with Reed–Solomon, and kept only if the version byte is ours. The
  loudness does not matter, only which tone is loudest. Sample-rate error of up to 0.2 %
  (37 Hz at the top tone, under half the tone spacing) is tolerated.
- **Interfaces:** `SoundOut` (rep's phone) and `SoundIn` (student's phone) in `:core`;
  `AudioTrack` and `AudioRecord` behind them in `:app` (CLAUDE.md: hardware behind
  interfaces).
- **Tests without phones** (`SoundModemTest`, `SoundIoTest`): frames go through synthesised
  rooms: noise louder than the sound, a very quiet speaker, a clock off by ±0.2 %, echoes
  up to 35 ms, clipping, 16-bit samples, 44.1 kHz, steady whistles at a tone's frequency,
  speech-band sounds, four tones wiped out, a frame cut off halfway, two frames in one
  recording, silence and noise (nothing found), and joining a repeating broadcast at any
  moment. A listener keeps only the last 6 seconds of sound in memory.

## Changed 2026-12-08: short range on real phones

The first two-phone test heard near-ultrasound only at short range. Changed: the band moved
down from 18.0–19.5 kHz to 17.0–18.5 kHz, where phone speakers and microphones are stronger;
tones doubled from 40 ms to 80 ms (a frame from 2.5 s to 5 s); playback raised from 0.8 to
0.95 of full scale; and a warning when the rep's media volume is low. The 80 ms tone is
measured in two halves because measuring it in one piece would halve the tolerance to pitch
error (a moving phone). The 13-byte frame and the server are unchanged, but **phones on the
old version cannot hear the new one**, and the other way round. How much range this gains is
not yet measured on phones. Testing builds have a **Sound test** card that shows what a
phone hears.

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
