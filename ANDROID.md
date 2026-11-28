# Classic in an Android app

How an app hands a MIDI piece to Classic and gets a piano in a hall out of the phone's speaker. Plain Java, no build system needed: the sources compile with the app.

## 1. What goes where

| part | where it lives | size |
|---|---|---|
| engine: `src/io/github/shumtugle/classic/` | copied into the app's sources, package unchanged | ~50 KB of code |
| player: `android/io/github/shumtugle/classic/android/ClassicPlayer.java` | the same | one file |
| instrument folder (the piano) | **not in the APK**: downloaded once into the app's own storage | hundreds of MB |

Copy both source folders as they are and note in the app's notes which commit of Classic they came from. Do not edit them in the app: improvements go back here, so every app gets them.

## 2. The instrument

An instrument is a folder: `instrument.txt` plus the recordings as raw 16-bit stereo, and `CREDITS.txt`. It is far too big for an APK, so it comes as a downloadable part from the shared warehouse, unpacked into the app's own files:

```
<app files>/classic/piano/instrument.txt
<app files>/classic/piano/*.pcm
<app files>/classic/piano/CREDITS.txt
```

The part arrives packed: an uncompressed archive of recordings squeezed without loss to about a fifth of their raw size. Unpack the archive into a folder, then open it once into a playable folder on a background thread:

```java
Squeeze.openInstrument(packedFolder, new File(getFilesDir(), "classic/piano"));
```

The description `instrument.txt` is written last, so a folder interrupted halfway is never taken for a whole instrument. The packed folder can be deleted afterwards. Sizes, packed and opened: light (8 velocity layers) 126 MB and 629 MB; full (16 layers) 250 MB and 1.25 GB.

The recordings are mapped from storage, not read into memory: opening the instrument is quick and costs little memory, and a key's recording is paged in the first time it sounds.

**Credits are required.** The piano recordings are under a licence that asks for the author to be named. Show the line from `CREDITS.txt` in the app's about screen and on its page.

## 3. Playing a piece

```java
Instrument piano = Instrument.open(new File(getFilesDir(), "classic/piano"));
Score score = Score.parse(midiBytes);                  // any standard MIDI file, from a file or built in memory

ClassicPlayer player = new ClassicPlayer(piano, score, new ClassicPlayer.Listener() {
    @Override public void onEnd(boolean failed) {
        runOnUiThread(...);                            // called on the audio thread
    }
});
player.play();                                         // returns at once
...
double heard = player.position();                      // seconds heard so far, for a cursor or a pair of paws
player.stop();                                         // at once; onEnd still comes
```

An app that already writes a MIDI file for the system synthesizer changes one thing: the same bytes go to `Score.parse` instead of to a media player.

One player plays one score once. To change the tempo, start from the middle or play the next piece, make a new player; the old one is stopped first.

## 4. A library of pieces

- **Going on where the listener stopped, or a jump.** `score.from(seconds)` gives the rest of the score starting at zero, with the pedals where the player had them at that moment. Make a new player with it; the position you show is `seconds + player.position()`.
- **Length before playing.** `Performance.duration(score, hall)` is exact: the score, then time for the room, the last two seconds fading whatever still rings. The player ends at that very moment.
- **Even loudness from piece to piece.** `Performance.master(score, -20)` gives the overall loudness that brings a piece near -20 loudness units, judged from how hard and how often the keys are struck, without playing anything. Measured on six pieces: a spread of 8 units without it, 3 with it. A catalogue measured once on a computer can do better and store each piece's own level.

## 5. Choices

```java
new ClassicPlayer(piano, score, ClassicPlayer.Room.GRAND, true, 0.7f, listener);
```

- **Room** — `NATURAL` (default: the hall stays behind the instrument, as from good seats), `GRAND` (a large hall for mood: the echo twice as loud and a little longer), `NONE`.
- **Strings** — `true` (default): free strings sing along under the pedal. `false` saves about a fifth of the work.
- **Master** — overall loudness, 0.7 by default; for many pieces in a row use `Performance.master(score, -20)` (section 4).
- **Pedalling** — automatic: a score without pedalling is pedalled by `Pedal.auto` (the pedal follows the harmony in the bass and changes late, like a pianist's), a score with a player's own pedalling is left alone. Nothing to switch.

## 6. What the player does for you, and why

- **Its own thread, top priority.** Drawing the hall and the strings takes a moment and happens there too, never on the main thread.
- **The phone's native rate, stereo, floating point.** Native rate avoids resampling in the system; stereo because some phones play a mono stream as silence.
- **Position from the speaker.** `position()` counts frames the speaker has played, not frames rendered, so a cursor does not run ahead by the buffer.
- **End known in advance.** `onEnd` comes at `Performance.duration(...)`: after the last note and the room's answer, not at the last note.

## 7. Without the player

The engine has no platform classes. An app with its own audio thread can drive it directly:

```java
Performance p = new Performance(score, piano, rate, Hall.natural(rate), Resonance.standard(rate), 0.7f);
int n = p.render(left, right, frames);                 // fewer than asked only at the very end
```

For keys pressed live by a finger, `Sampler` takes `keyDown`, `keyUp` and `control` and renders into the same kind of buffers.

## 8. Before shipping

- [ ] The instrument downloads in the background, and the app says plainly when it is not there yet.
- [ ] `CREDITS.txt` line in the about screen and on the page.
- [ ] Played through on the phone end to end: start, stop in the middle, a second piece after the first.
- [ ] The app's notes say which commit of Classic it carries.
