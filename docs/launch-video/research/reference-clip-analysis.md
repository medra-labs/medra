# Reference video analysis

File analysed: a copy of the upload, `media/ref.mp4`. Everything below is either **[measured]** (ffprobe/ffmpeg/numpy numbers), **[seen]** (I looked at the frames), or **[inferred]**. I cannot hear audio; all sound statements come from measurements and the spectrogram.

## Important finding first

This does not look like an edited piece. It is a **10.8 s vertical selfie clip from TikTok, saved from the app**: about 6.8 s of one continuous handheld shot, then the **TikTok watermark end card** (logo plus an animated search bar) that the app appends when you download a video. There is exactly one real cut in the file. The "spectacular edit, with the sound" quality the owner perceives is therefore mostly (a) the raw footage and the camera moves, and (b) the app's own end-card animation and its loud sound sting. There is no music, no designed sound layer and no editing rhythm to speak of. The useful lessons are about the camera, the reveal and the end-card/sting, not about a cutting style. I could be wrong if the owner was thinking of a different file, so worth confirming.

## Summary

A woman with big black glasses and a black top films herself on a moving escalator at an airport, tilted so the escalator drops away below her. Behind and below her is a dense column of people (many in matching pink/maroon patterned clothes and white headscarves) going up the opposite side; some look at the camera. A small white caption reads "En aeropuerto de indonesia" for the whole shot. She is smiling and, by the spectrogram, probably talking or laughing over crowd noise. The camera swings down to the escalator and back up. At 6.83 s the picture hard-cuts to a dark navy TikTok end card, a loud low "thump" sting hits at the same instant, the logo and a search bar animate, a handle is typed in, and the last 2.5 s are silent. It feels spontaneous, warm, and crowded; then abruptly corporate.

## Technical facts [measured]

| Item | Value |
|---|---|
| Container duration | 10.87 s (video stream 10.83 s, 325 frames; audio 10.865 s) |
| Video | H.264 High, 576x1024 (9:16), 30 fps constant, about 1.5 Mb/s, yuv420p, bt709 |
| Audio | AAC-LC, stereo, 44.1 kHz, 128 kb/s; left/right correlation 0.93 (near-mono) |
| Loudness | integrated -14.9 LUFS, loudness range 10.8 LU, peak about 0 dBFS (clips at the sting) |
| Metadata | encoder Lavf58, an "aigc_info" tag with label type 0, and a TikTok-style video id; consistent with a TikTok download |
| Cuts | scene filter at thresholds 0.1, 0.2, 0.3, 0.4 and 0.06 all find only one cut, at 6.833 s. At 0.02-0.04 it also fires at 1.8 s, 1.63 s, 2.27 s, 7.1 s etc., but those are camera motion and the end-card animation, not cuts |

## Shot-by-shot and sound-by-sound

Times are seconds. Audio levels are RMS per 100 ms window from `scripts/audio.py`.

| Time | Picture [seen] | Sound [measured, then inferred] |
|---|---|---|
| 0.00-1.00 | Selfie, her face left-centre, big smile, looking into lens. Crowd on the escalator above-right, behind. Caption bottom-centre. Watermark with handle small at left-middle. Slight handheld sway. | Level about -20 dBFS RMS with sharp 10 ms peaks every ~0.1-0.2 s (0.01, 0.08, 0.25 s). Harmonic bands 300-3000 Hz: speech or laughter, [inferred]. Low-frequency vertical streaks: wind/handling thumps or crowd rumble. |
| 1.00-1.70 | Camera drifts, she turns away from lens; crowd fills top. | Level drops to -31 to -35 dB (a quiet dip, about 12 dB under the opening). |
| 1.70-2.40 | Fast tilt/swing downwards (about 0.7 s): her face leaves the frame, view sweeps to the escalator handrail, a luggage cart, her arm and the crowd faces looking up. Motion blur. The scene filter fires around 1.8 s. | A new voiced phrase starts at 1.9 s and jumps to about -17 dB at 2.0 s: **+19 dB over the dip, the loudest stretch before the sting**. Strongest formant bands (about 300 Hz, 700 Hz, 1.4 kHz). Fits a person speaking or exclaiming as the camera moves [inferred]. The sound lands within a couple of frames of the camera swing. |
| 2.40-3.60 | Camera holds on the downward view: faces of schoolchildren-like crowd looking up toward camera, her arm and torso at left edge. No face of hers. | Continued voice-like energy, -20 to -25 dB, with a click at 3.4 s (centroid 5 kHz) and onset at 2.97 s. |
| 3.60-4.70 | She swings back into frame at about 3.67 s, smiling, camera pulled slightly back; watermark at left. | Dip to -35 dB at 3.7-3.9, then one transient at 4.0 s (-7.6 dB peak, the second-largest onset). |
| 4.70-5.70 | Handheld sway, framing a bit wider; the watermark has moved to bottom-right. | Quiet bed, -31 to -36 dB, small broadband noise around 5.3-5.5 s. |
| 5.70-6.83 | Same framing, she smiles closer to the lens, ceiling and the open hall above her. | Another voiced burst 5.8-6.3 s (to -21 dB), then fades to -34 dB by 6.6 s. |
| **6.833** | **Hard cut** (frame 205 is the first end-card frame; scene score is the max in the file). Warm daylight image to flat navy (about #0E0E1C), white-on-navy logo. No dissolve, no pre-roll. | Audio drops to about -58/-82 dB peak for about 30 ms (6.83-6.85 s), then a **full-scale hit at 6.86 s** (peak -0.2 dB). So the hit follows the cut by about 1 frame (about 25-30 ms). Energy in 80-130 Hz plus a strong 700-1000 Hz tone (centroid ~100 Hz in the 0.1 s windows): a low thump with a bright tone [measured]. |
| 6.83-7.20 | TikTok logo (note plus wordmark) at centre; below it a thick horizontal bar slides in from the left in cyan and red (the brand's offset colours). | Sting sustained near -5 dB RMS until 7.1 s. |
| 7.20-7.80 | The bar settles into a white rounded search field; red and cyan edges offset (chromatic split) and then converge. | Level falls: -16 dB at 7.2, -10 dB at 7.3-7.4 (a second bump: tone at ~650 Hz), -19 at 7.5, -28 at 7.6. |
| 7.80-8.30 | Search icon and music-note icon appear in the bar; a handle is typed (about 7.9-8.3 s). | Decaying tail, -38 dB to -68 dB, ending in digital zero at 8.3 s. Possibly small typing ticks at 8.1-8.2 (centroid 2.6-3.3 kHz at about -65 dB); too quiet to matter and I cannot confirm them. |
| 8.30-10.83 | Static end card, handle fully typed, nothing moves. | **Digital silence (exactly zero)** for 2.5 s. silencedetect: silence from 8.05 s (at -45 dB) to the end. |

Contact sheets and plots are listed at the end.

## What I could and could not determine

- **Music / BPM: none found.** The spectrogram shows no steady beat grid, no sustained pad and no riser; the only periodic structure is speech syllables. I did not compute a BPM because there is nothing to anchor one to. Cuts-on-beat statistics are therefore not meaningful: there is one cut.
- **Voice:** voice-like harmonic structure is present 0-3.7 s and 5.8-6.3 s. I cannot tell the language or words. [inferred: her speaking or laughing over crowd]
- **Layers [inferred]:** (1) on-location production sound with crowd and handling noise, (2) the app-added end-card sting. There are no designed whooshes, risers or UI clicks except possibly the end-card ones.
- **Sound vs picture at the cut [measured]:** audio hit is about 1 frame (about 25-30 ms) after the first end-card frame, with a 30 ms dip immediately before it. At 30 fps one frame is 33 ms, so "audio on the cut, maybe one frame late" is the honest description. The dip before the hit is a tiny pre-hit silence, an old trick that makes the hit feel bigger.

## Techniques that make it work

1. **A single decisive cut, with sound slamming in on it (6.83 s).** The shift is large in picture (saturated, busy, daylight to flat dark) and in sound (about -34 dB murmur to near 0 dBFS in under 40 ms, +30 dB). The cut and the hit are within one frame of each other, so the viewer reads them as one event. Whatever the origin, this is the sync that makes it feel "edited".
2. **Dynamics, not a track.** The audio is the story: quiet, loud voiced bursts (1.9-2.6 s, 5.8-6.3 s), dips (1.0-1.8, 3.7-3.9), then the full-scale sting, then silence. Loudness range 10.8 LU is large for 11 s.
3. **Sound leads or matches the camera move.** The dip at 1.1-1.8 s ends and voice energy jumps at 1.9-2.0 s, as the camera finishes its swing downwards (frame measurement from the 10 fps sheet: the swing is between about 1.7 and 2.4 s). So the exclamation lands with the movement, within a few frames. [I only have 100 ms resolution here, so I would not claim better than +/-100 ms.]
4. **Camera motion as the "edit".** The 0.7 s downward tilt (1.7-2.4 s) swaps the subject from her face to the crowd without a cut: it works like a whip pan with motion blur. The return to her face at 3.67 s is a second pass of the same move. It is a reveal: face, then what she is looking at, then face. Hard to copy exactly but easy to understand.
5. **Scale and repetition in the frame.** The long diagonal column of matching clothing and the escalator lines give a strong leading line and a texture of "hundreds of people" with one person in the foreground. Colour: warm pink/maroon crowd against grey-white architecture and a black top; skin tones stay clear. The face sits at the left third, the crowd at the right, the diagonal of the escalator crosses both.
6. **Typography:** a single small white sentence-case caption at the lower-centre (read as "En aeropuerto de indonesia", Spanish), static the whole 6.8 s, no animation, no outline beyond a soft shadow. It states place and does not compete with the face. The platform watermark hops position (left at start, bottom-right from about 4.9 s), which is app behaviour and not a design choice.
7. **The end card's micro-animation (6.83-8.3 s):** logo appears instantly; a bar sweeps in with a cyan/red split, settles, and a handle is typed. The red/cyan offset is a glitch-style "chromatic aberration" that echoes the brand colours. About 1.5 s of motion, followed by a hold. It gives the eye something to follow after a hard cut.
8. **Silence (8.3-10.83 s):** exact digital zero, after a sting that decays over 1.4 s. Because everything before it was loud, the silence reads as a full stop. In the app it is probably there because nothing is playing, not designed [inferred].
9. **Pacing curve:** one long take of 6.8 s with internal rhythm from camera and voice (energy peaks at roughly 0.0, 2.0, 3.2, 4.0, 6.0 s, quiet at 1.5, 3.8, 5.0, 6.6 s), then a very short, sharp coda. Roughly 63 % observational, 14 % end-card motion, 23 % held silence.

## Ideas that could carry over to a video about a person and their AI agents growing together

These are possibilities drawn from the above, not recommendations for what Medra should do.

- **Let a camera move or a change of focus be the transition** (face to what they are looking at to face) instead of a cut, so the relationship between a person and what they look at is visible.
- **Put the person's own voice and ambient sound first,** with level changes carrying the emotional line, and add designed sound only at one or two moments where something changes.
- **One hard cut with sound landing within a frame of it,** used once, for the moment something shifts (for example, from the person alone to the person with their agents). A short dip in sound just before the hit adds weight.
- **Use full silence after the loudest point** to let a final line or title be read. Only works if silence is rare earlier.
- **Keep text small, plain and constant** when it states a fact (place, date, who), and animate text only at the moment of change (the typed handle shows a way to show something "being written").
- **A repeated visual pattern with one different element** (a crowd of identical clothes and one person with a camera) could be an image of many agents and one person; the diagonal leading line and clear foreground give structure.
- **Accidental or app-made polish has limits:** this clip is compelling mostly because it is unplanned and warm, and the polish arrives only at the end. A planned video may want that contrast (human and unscripted, then clean and structured) rather than uniform polish.

## Files

The clip, its frames, its audio and the plots are not in the repo. The clip is a third party's video, so only this text is kept. The frame timestamps above refer to the clip's own timeline.
