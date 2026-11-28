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
