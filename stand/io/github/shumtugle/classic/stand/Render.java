package io.github.shumtugle.classic.stand;

import io.github.shumtugle.classic.Hall;
import io.github.shumtugle.classic.Instrument;
import io.github.shumtugle.classic.Performance;
import io.github.shumtugle.classic.Score;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Plays a MIDI file into a WAV file on a computer, with the same code the
 * phone runs, and reports what the limiter had to do.
 *
 * Usage: Render INSTRUMENT_FOLDER MIDI_FILE OUTPUT.wav [options]
 *   --dry            no hall
 *   --grand          the large hall instead of the natural one
 *   --no-resonance   the strings do not sing along under the pedal
 *   --halo AMOUNT    how loudly they sing along (default 0.035)
 *   --auto-pedal     pedal a score that has no pedalling of its own
 *   --no-pedal       drop the pedalling of the score (to compare with the automatic one)
 *   --hall SECONDS   how long the hall rings (default 2.0)
 *   --wet AMOUNT     loudness of the echo (default 0.32)
 *   --master GAIN    overall loudness (default 0.7)
 *   --seconds N      stop after N seconds of music
 *   --from S         start S seconds into the score, pedals as they were there
 *   --level LUFS     set the overall loudness from the score to reach this loudness
 */
public final class Render {
    public static void main(String[] args) throws Exception {
        File folder = new File(args[0]);
        boolean dry = false, grand = false, autoPedal = false, noPedal = false, noResonance = false;
        double hallSeconds = -1, limit = 0, from = 0, level = 1;
        float wet = -1, master = 0.7f, halo = -1;
        for (int i = 3; i < args.length; i++) {
            if (args[i].equals("--dry")) dry = true;
            else if (args[i].equals("--grand")) grand = true;
            else if (args[i].equals("--auto-pedal")) autoPedal = true;
            else if (args[i].equals("--no-pedal")) noPedal = true;
            else if (args[i].equals("--no-resonance")) noResonance = true;
            else if (args[i].equals("--halo")) halo = Float.parseFloat(args[++i]);
            else if (args[i].equals("--hall")) hallSeconds = Double.parseDouble(args[++i]);
            else if (args[i].equals("--wet")) wet = Float.parseFloat(args[++i]);
            else if (args[i].equals("--master")) master = Float.parseFloat(args[++i]);
            else if (args[i].equals("--seconds")) limit = Double.parseDouble(args[++i]);
            else if (args[i].equals("--from")) from = Double.parseDouble(args[++i]);
            else if (args[i].equals("--level")) level = Double.parseDouble(args[++i]);
        }
        int rate = 48000;
        long t0 = System.nanoTime();
        Instrument piano = Instrument.open(folder);
        Score score = Score.read(new FileInputStream(args[1]));
        if (noPedal) score = score.withoutPedal();
        if (autoPedal) score = io.github.shumtugle.classic.Pedal.auto(score);
        if (from > 0) score = score.from(from);
        if (level <= 0) master = Performance.master(score, level);
        Hall hall;
        if (dry) hall = null;
        else if (hallSeconds < 0 && wet < 0) hall = grand ? Hall.grand(rate) : Hall.natural(rate);
        else hall = new Hall(rate, hallSeconds > 0 ? hallSeconds : grand ? 2.4 : 2.0, wet >= 0 ? wet : grand ? 0.7f : 0.32f);
        Performance performance = new Performance(score, piano, rate, hall,
                noResonance ? null : halo >= 0 ? new io.github.shumtugle.classic.Resonance(rate, halo)
                        : io.github.shumtugle.classic.Resonance.standard(rate), master);

        int block = 512;
        float[] left = new float[block], right = new float[block];
        File out = new File(args[2]);
        OutputStream wav = new BufferedOutputStream(new FileOutputStream(out), 1 << 16);
        header(wav, 0, rate);
        long frames = 0, bent = 0;
        float peak = 0;
        double sum = 0;
        long stopAt = limit > 0 ? (long) (limit * rate) : Long.MAX_VALUE;
        double fadeFrames = 2.0 * rate;
        while (true) {
            int n = performance.render(left, right, block);
            for (int i = 0; i < n; i++) {
                float l = left[i], r = right[i];
                if (frames + i >= stopAt) {
                    // a gentle fade instead of a cut when only an excerpt is wanted
                    float g = (float) Math.max(0, 1 - (frames + i - stopAt) / fadeFrames);
                    l *= g;
                    r *= g;
                }
                peak = Math.max(peak, Math.max(Math.abs(l), Math.abs(r)));
                if (Math.abs(l) > 0.89f || Math.abs(r) > 0.89f) bent++;
                sum += l * l + r * r;
                short16(wav, l);
                short16(wav, r);
            }
            frames += n;
            if (n < block || frames >= stopAt + fadeFrames) break;
        }
        wav.close();
        fixHeader(out, frames, rate);
        double seconds = frames / (double) rate;
        System.out.printf(java.util.Locale.ROOT,
                "%s: %.1f s of sound, %d events, rendered in %.1f s; peak %.1f dBFS, rms %.1f dBFS, limited frames %d, voices at most %d%n",
                out.getName(), seconds, score.size(), (System.nanoTime() - t0) / 1e9,
                20 * Math.log10(Math.max(1e-9, peak)), 10 * Math.log10(Math.max(1e-18, sum / (2 * frames))), bent, performance.mostVoices());
    }

    private static int dither = 1;

    private static void short16(OutputStream out, float x) throws IOException {
        dither = dither * 1103515245 + 12345;
        float tpdf = ((dither >>> 16) & 0xFF) / 256f - ((dither >>> 8) & 0xFF) / 256f;
        int v = Math.round(x * 32767f + tpdf);
        v = Math.max(-32768, Math.min(32767, v));
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
    }

    private static void header(OutputStream out, long frames, int rate) throws IOException {
        long data = frames * 4;
        out.write("RIFF".getBytes("US-ASCII"));
        int32(out, (int) (36 + data));
        out.write("WAVEfmt ".getBytes("US-ASCII"));
        int32(out, 16);
        out.write(1); out.write(0);
        out.write(2); out.write(0);
        int32(out, rate);
        int32(out, rate * 4);
        out.write(4); out.write(0);
        out.write(16); out.write(0);
        out.write("data".getBytes("US-ASCII"));
        int32(out, (int) data);
    }

    private static void fixHeader(File file, long frames, int rate) throws IOException {
        java.io.RandomAccessFile raf = new java.io.RandomAccessFile(file, "rw");
        java.io.ByteArrayOutputStream b = new java.io.ByteArrayOutputStream();
        header(b, frames, rate);
        raf.write(b.toByteArray());
        raf.close();
    }

    private static void int32(OutputStream out, int v) throws IOException {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }
}
