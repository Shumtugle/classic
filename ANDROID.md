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

## 4. Choices

```java
new ClassicPlayer(piano, score, ClassicPlayer.Room.GRAND, true, 0.7f, listener);
```

- **Room** — `NATURAL` (default: the hall stays behind the instrument, as from good seats), `GRAND` (a large hall for mood: the echo twice as loud and a little longer), `NONE`.
- **Strings** — `true` (default): free strings sing along under the pedal. `false` saves about a fifth of the work.
- **Master** — overall loudness, 0.7 by default. Recordings of real playing are quiet: a soft piece can sit 7 dB below a loud one. An app that plays many pieces in a row may want to set this per piece.
- **Pedalling** — automatic: a score without pedalling is pedalled by `Pedal.auto` (the pedal follows the harmony in the bass and changes late, like a pianist's), a score with a player's own pedalling is left alone. Nothing to switch.

## 5. What the player does for you, and why

- **Its own thread, top priority.** Drawing the hall and the strings takes a moment and happens there too, never on the main thread.
- **The phone's native rate, stereo, floating point.** Native rate avoids resampling in the system; stereo because some phones play a mono stream as silence.
- **Position from the speaker.** `position()` counts frames the speaker has played, not frames rendered, so a cursor does not run ahead by the buffer.
- **End after the echo.** `onEnd` comes when the last string and the last echo have died away, not at the last note.

## 6. Without the player

The engine has no platform classes. An app with its own audio thread can drive it directly:

```java
Performance p = new Performance(score, piano, rate, Hall.natural(rate), Resonance.standard(rate), 0.7f);
int n = p.render(left, right, frames);                 // fewer than asked only at the very end
```

For keys pressed live by a finger, `Sampler` takes `keyDown`, `keyUp` and `control` and renders into the same kind of buffers.

## 7. Before shipping

- [ ] The instrument downloads in the background, and the app says plainly when it is not there yet.
- [ ] `CREDITS.txt` line in the about screen and on the page.
- [ ] Played through on the phone end to end: start, stop in the middle, a second piece after the first.
- [ ] The app's notes say which commit of Classic it carries.
