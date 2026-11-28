# Classic

A sound module for other apps: a standard MIDI file goes in, a believable acoustic piano comes out. Plain Java with no platform classes, so the same code renders a WAV file on a computer and feeds the audio output of a phone.

Status: 0.1, works on a computer; not yet on a phone.

## What it does

- **Reads MIDI files** — every track and channel, tempo changes anywhere in the file; keys, the sustain pedal and the soft pedal.
- **Plays a sampled instrument** — many velocity layers, each recording stretched at most a semitone, cubic interpolation.
- **Treats the sustain pedal as a position, not a switch.** Half pedalling only partly damps a string, as on a real piano. A string sounds while its key is down and then while the pedal holds its damper off; the top strings have no dampers.
- **Plays the mechanics too:** the damper landing on a string (quieter the longer the key was held), the pedal going down and up. A key struck again fades its previous sound in a quarter of a second.
- **Lets the free strings sing along under the pedal.** With the dampers lifted, strings nobody struck answer the music through their partials: the halo a pianist hears when the pedal goes down. The answer of all 88 open strings is drawn once and the sound is convolved with it while the pedal lets it in; when the dampers fall, the halo dies with them.
- **Pedals a score that has none** (`Pedal.auto`), as a pianist would for most music: the pedal changes with the harmony, read from the bass, and changes late — up as the new bass note sounds, down again a moment after. Where the harmony moves too fast it stays up; where a melody runs through many notes foreign to the harmony it goes down only part way.
- **Puts the instrument in a hall** — two to choose from: *natural* (the default: the echo stays behind the instrument, as from good seats) and *grand* (a large, generous hall for mood, the echo twice as loud and a little longer). The hall's answer to a clap is drawn once — early reflections, then a dense tail that dies away sooner in the treble than in the bass — and the sound is convolved with it in blocks of 1024 frames, so the cost does not depend on the length of the tail.

## Use

```java
Instrument piano = Instrument.open(new File("piano"));     // an instrument folder, see below
Score score = Pedal.auto(Score.read(new FileInputStream("piece.mid")));  // keeps a player's own pedalling
Hall hall = Hall.natural(48000);                             // or Hall.grand(48000), or null for none
Performance p = new Performance(score, piano, 48000, hall, 0.7f);

float[] left = new float[512], right = new float[512];
int n;
while ((n = p.render(left, right, 512)) > 0) {
    // hand n frames to the audio output; fewer than asked means the end
    if (n < 512) break;
}
```

`render` may be called from the audio thread; events land on their exact frame, and the end comes after the last string and the last echo have died away.

## On a phone

See [ANDROID.md](ANDROID.md): where the pieces go, the player that feeds the audio output, and what to check before shipping.

## Instrument folder

A text file `instrument.txt` and the recordings as raw 16-bit little-endian stereo. The recordings are mapped from their files rather than read, so a large instrument costs little memory until it is played.

```
rate 48000
velocity-track 0.73                # share of loudness that comes from velocity on top of the recording
damper-fade 2                      # dB per second of hold by which the damper noise gets quieter
zone LOWKEY HIGHKEY CENTER LOWVEL HIGHVEL CENTS GAIN_DB DAMPED RELEASE_S FILE
damper KEY GAIN_DB FILE
pedal-down GAIN_DB FILE
pedal-up GAIN_DB FILE
```

`RELEASE_S` is how long a string takes to fall by 60 dB once its damper is down (or once its key is up, for strings without dampers).

## Build and listen on a computer

```sh
sh build.sh
java -cp build io.github.shumtugle.classic.stand.Render PIANO_FOLDER piece.mid out.wav
java -cp build io.github.shumtugle.classic.stand.Render PIANO_FOLDER piece.mid dry.wav --dry --seconds 40
python3 stand/clicks.py out.wav        # looks for clicks
```

Options: `--from S` (start S seconds in), `--level LUFS` (even loudness), `--dry` (no hall), `--no-resonance`, `--halo AMOUNT` (default 0.035), `--grand` (the large hall), `--auto-pedal`, `--no-pedal` (drop the score's own pedalling, to compare), `--hall SECONDS`, `--wet AMOUNT`, `--master GAIN`, `--seconds N`.

## Licence

The code is under the MIT licence. Instruments are not part of this repository; each comes with its own licence.
