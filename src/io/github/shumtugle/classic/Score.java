package io.github.shumtugle.classic;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Arrays;

/**
 * The events of a standard MIDI file that matter to a piano, in the order
 * they sound and timed in seconds: keys going down and up, and the pedals.
 * Every track and every channel is read; tempo changes anywhere in the file
 * are honoured.
 */
public final class Score {
    public static final int KEY_DOWN = 1, KEY_UP = 2, CONTROL = 3;

    /** Seconds from the start. */
    public final double[] time;
    /** One of the kinds above. */
    public final int[] kind;
    /** Key number or controller number. */
    public final int[] a;
    /** Velocity or controller value. */
    public final int[] b;
    /** Seconds until the last event. */
    public final double length;

    private Score(double[] time, int[] kind, int[] a, int[] b) {
        this.time = time;
        this.kind = kind;
        this.a = a;
        this.b = b;
        this.length = time.length == 0 ? 0 : time[time.length - 1];
    }

    public int size() {
        return time.length;
    }

    /** True when the player used the sustain pedal anywhere in the piece. */
    public boolean hasPedal() {
        for (int i = 0; i < kind.length; i++) if (kind[i] == CONTROL && a[i] == 64) return true;
        return false;
    }

    /**
     * The rest of the score from a moment on, starting at zero: for going on
     * where the listener stopped, or for a jump. Keys struck before the moment
     * are left out; the pedals are where the player had them at that moment.
     */
    public Score from(double seconds) {
        int pedal = -1, soft = -1, first = 0;
        while (first < size() && time[first] < seconds) {
            if (kind[first] == CONTROL && a[first] == 64) pedal = b[first];
            if (kind[first] == CONTROL && a[first] == 67) soft = b[first];
            first++;
        }
        int extra = (pedal >= 0 ? 1 : 0) + (soft >= 0 ? 1 : 0);
        int n = size() - first + extra;
        double[] t = new double[n];
        int[] k = new int[n], x = new int[n], y = new int[n];
        int j = 0;
        if (pedal >= 0) { k[j] = CONTROL; x[j] = 64; y[j++] = pedal; }
        if (soft >= 0) { k[j] = CONTROL; x[j] = 67; y[j++] = soft; }
        for (int i = first; i < size(); i++, j++) {
            t[j] = time[i] - seconds;
            k[j] = kind[i];
            x[j] = a[i];
            y[j] = b[i];
        }
        return new Score(t, k, x, y);
    }

    /**
     * Roughly how loud the piece will sound, in loudness units against full
     * scale, played with the default loudness in the natural hall; told from
     * how hard and how often the keys are struck, without playing anything.
     * Off by up to about two units either way.
     */
    public double loudness() {
        int notes = 0;
        double energy = 0, firstOnset = -1, lastOnset = 0;
        for (int i = 0; i < size(); i++) {
            if (kind[i] != KEY_DOWN) continue;
            double v = b[i] / 127.0;
            double g = Math.pow(10, (-18 + 18 * v) / 20) * (0.27 + 0.73 * v * v);
            energy += g * g;
            notes++;
            if (firstOnset < 0) firstOnset = time[i];
            lastOnset = time[i];
        }
        if (notes == 0) return -70;
        double perSecond = notes / (lastOnset - firstOnset + 1);
        double e = 10 * Math.log10(energy / notes) + 10 * Math.log10(perSecond);
        return 0.79 * e - 19.22;
    }

    /** The same score without its sustain pedalling. */
    public Score withoutPedal() {
        int n = 0;
        for (int i = 0; i < size(); i++) if (!(kind[i] == CONTROL && a[i] == 64)) n++;
        double[] t = new double[n];
        int[] k = new int[n], x = new int[n], y = new int[n];
        for (int i = 0, j = 0; i < size(); i++) {
            if (kind[i] == CONTROL && a[i] == 64) continue;
            t[j] = time[i]; k[j] = kind[i]; x[j] = a[i]; y[j++] = b[i];
        }
        return new Score(t, k, x, y);
    }

    /**
     * A score from loose events, put in playing order: by time, and at the
     * same moment a key going up first, then the pedals, then a key going down.
     */
    static Score of(double[] time, int[] kind, int[] a, int[] b, int count) {
        Integer[] order = new Integer[count];
        for (int i = 0; i < count; i++) order[i] = i;
        final double[] t = time;
        final int[] k = kind;
        Arrays.sort(order, new java.util.Comparator<Integer>() {
            @Override public int compare(Integer x, Integer y) {
                int c = Double.compare(t[x], t[y]);
                return c != 0 ? c : rank(k[x]) - rank(k[y]);
            }
        });
        double[] t2 = new double[count];
        int[] k2 = new int[count], a2 = new int[count], b2 = new int[count];
        for (int i = 0; i < count; i++) {
            int j = order[i];
            t2[i] = time[j];
            k2[i] = kind[j];
            a2[i] = a[j];
            b2[i] = b[j];
        }
        return new Score(t2, k2, a2, b2);
    }

    private static int rank(int kind) {
        return kind == KEY_UP ? 0 : kind == CONTROL ? 1 : 2;
    }

    public static Score read(InputStream in) throws IOException {
        ByteArrayOutputStream all = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) all.write(buffer, 0, n);
        return parse(all.toByteArray());
    }

    public static Score parse(byte[] data) throws IOException {
        Reader r = new Reader(data);
        if (r.u32() != 0x4D546864) throw new IOException("not a MIDI file");
        int headerLength = (int) r.u32();
        int start = r.pos;
        r.u16(); // format: every track is merged anyway
        int tracks = r.u16();
        int division = (short) r.u16();
        r.pos = start + headerLength;

        // raw events: tick, order within the file, then the payload
        long[] packed = new long[1024];
        int[] payload = new int[1024];
        int count = 0;
        // tempo changes: tick and microseconds per quarter note
        long[] tempoTick = new long[16];
        int[] tempoValue = new int[16];
        int tempos = 0;

        for (int t = 0; t < tracks && r.pos + 8 <= data.length; t++) {
            long id = r.u32();
            int length = (int) r.u32();
            int end = Math.min(data.length, r.pos + length);
            if (id != 0x4D54726B) { r.pos = end; t--; continue; }
            long tick = 0;
            int status = 0;
            while (r.pos < end) {
                tick += r.vlq();
                int first = r.u8();
                if (first == 0xFF) {
                    int type = r.u8();
                    int size = r.vlq();
                    if (type == 0x51 && size == 3) {
                        int value = (r.u8() << 16) | (r.u8() << 8) | r.u8();
                        if (tempos == tempoTick.length) {
                            tempoTick = Arrays.copyOf(tempoTick, tempos * 2);
                            tempoValue = Arrays.copyOf(tempoValue, tempos * 2);
                        }
                        tempoTick[tempos] = tick;
                        tempoValue[tempos++] = value;
                    } else {
                        r.pos += size;
                    }
                    if (type == 0x2F) break;
                    continue;
                }
                if (first == 0xF0 || first == 0xF7) { r.pos += r.vlq(); continue; }
                int d1;
                if (first < 0x80) { d1 = first; } else { status = first; d1 = -1; }
                int high = status & 0xF0;
                if (high == 0xC0 || high == 0xD0) { if (d1 < 0) r.u8(); continue; }
                if (d1 < 0) d1 = r.u8();
                int d2 = r.u8();
                int kind;
                if (high == 0x90 && d2 > 0) kind = KEY_DOWN;
                else if (high == 0x80 || high == 0x90) kind = KEY_UP;
                else if (high == 0xB0) kind = CONTROL;
                else continue;
                if (count == packed.length) {
                    packed = Arrays.copyOf(packed, count * 2);
                    payload = Arrays.copyOf(payload, count * 2);
                }
                // a key going up sorts before one going down at the same tick
                int rank = kind == KEY_UP ? 0 : kind == CONTROL ? 1 : 2;
                packed[count] = (tick << 24) | ((long) rank << 22) | count;
                payload[count++] = (kind << 16) | (d1 << 8) | d2;
            }
            r.pos = end;
        }

        long[] order = Arrays.copyOf(packed, count);
        Arrays.sort(order);
        long[] tt = Arrays.copyOf(tempoTick, tempos);
        int[] tv = Arrays.copyOf(tempoValue, tempos);
        sortTempos(tt, tv);

        double[] time = new double[count];
        int[] kind = new int[count], a = new int[count], b = new int[count];
        for (int i = 0; i < count; i++) {
            long tick = order[i] >>> 24;
            int p = payload[(int) (order[i] & 0x3FFFFF)];
            time[i] = seconds(tick, division, tt, tv);
            kind[i] = p >>> 16;
            a[i] = (p >> 8) & 0x7F;
            b[i] = p & 0x7F;
        }
        return new Score(time, kind, a, b);
    }

    private static void sortTempos(long[] tick, int[] value) {
        for (int i = 1; i < tick.length; i++)
            for (int j = i; j > 0 && tick[j] < tick[j - 1]; j--) {
                long t = tick[j]; tick[j] = tick[j - 1]; tick[j - 1] = t;
                int v = value[j]; value[j] = value[j - 1]; value[j - 1] = v;
            }
    }

    private static double seconds(long tick, int division, long[] tempoTick, int[] tempoValue) {
        if (division < 0) {
            int fps = -(division >> 8);
            int perFrame = division & 0xFF;
            return tick / (double) (fps * perFrame);
        }
        double seconds = 0;
        long at = 0;
        int tempo = 500000;
        for (int i = 0; i < tempoTick.length && tempoTick[i] < tick; i++) {
            seconds += (tempoTick[i] - at) * tempo / 1e6 / division;
            at = tempoTick[i];
            tempo = tempoValue[i];
        }
        return seconds + (tick - at) * tempo / 1e6 / division;
    }

    private static final class Reader {
        final byte[] d;
        int pos;

        Reader(byte[] d) { this.d = d; }

        int u8() throws IOException {
            if (pos >= d.length) throw new IOException("MIDI file ends early");
            return d[pos++] & 0xFF;
        }

        int u16() throws IOException { return (u8() << 8) | u8(); }

        long u32() throws IOException { return ((long) u16() << 16) | u16(); }

        int vlq() throws IOException {
            int value = 0;
            for (int i = 0; i < 4; i++) {
                int c = u8();
                value = (value << 7) | (c & 0x7F);
                if (c < 0x80) break;
            }
            return value;
        }
    }
}
