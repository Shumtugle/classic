package io.github.shumtugle.classic;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.ShortBuffer;
import java.nio.channels.FileChannel;

/**
 * A lossless packing for the raw 16-bit stereo recordings of an instrument,
 * about half their size, so that an instrument travels light and is opened
 * back into raw recordings once, where it is going to play. Each block of
 * frames is turned into the middle and the difference of the two channels;
 * each of those is predicted from its last few values by whichever of four
 * simple rules guesses best, and only the misses are written, in a code
 * that spends few bits on small numbers.
 */
public final class Squeeze {
    private static final int MAGIC = 0x434C5131;
    private static final int BLOCK = 4096;
    /** Below this many ones a miss is coded in full; beyond it, written plain. */
    private static final int ESCAPE = 31;

    private Squeeze() {
    }

    /** Packs a raw recording file into a packed one. */
    public static void pack(File raw, File packed) throws IOException {
        short[] frames = read(raw);
        OutputStream out = new BufferedOutputStream(new FileOutputStream(packed), 1 << 16);
        try {
            encode(frames, out);
        } finally {
            out.close();
        }
    }

    /** Opens a packed file back into a raw recording file. */
    public static void unpack(File packed, File raw) throws IOException {
        InputStream in = new BufferedInputStream(new FileInputStream(packed), 1 << 16);
        short[] frames;
        try {
            frames = decode(in);
        } finally {
            in.close();
        }
        ByteBuffer bytes = ByteBuffer.allocate(frames.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        bytes.asShortBuffer().put(frames);
        FileOutputStream out = new FileOutputStream(raw);
        try {
            out.write(bytes.array());
        } finally {
            out.close();
        }
    }

    /**
     * Opens a packed instrument folder into a playable one: every packed
     * recording is opened back into raw, the small text files are copied,
     * and the instrument's description is written last, so a folder cut short
     * halfway is never taken for a whole instrument.
     */
    public static void openInstrument(File packed, File playable) throws IOException {
        playable.mkdirs();
        String[] names = packed.list();
        if (names == null) throw new IOException("no folder " + packed);
        java.util.Arrays.sort(names);
        for (String n : names) {
            File from = new File(packed, n);
            if (n.endsWith(".sq")) unpack(from, new File(playable, n.substring(0, n.length() - 3) + ".pcm"));
            else if (!n.equals(Instrument.MANIFEST) && from.isFile()) copy(from, new File(playable, n));
        }
        copy(new File(packed, Instrument.MANIFEST), new File(playable, Instrument.MANIFEST));
    }

    private static void copy(File from, File to) throws IOException {
        InputStream in = new FileInputStream(from);
        OutputStream out = new FileOutputStream(to);
        try {
            byte[] b = new byte[1 << 16];
            for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
        } finally {
            in.close();
            out.close();
        }
    }

    static short[] read(File raw) throws IOException {
        RandomAccessFile f = new RandomAccessFile(raw, "r");
        try {
            FileChannel c = f.getChannel();
            MappedByteBuffer m = c.map(FileChannel.MapMode.READ_ONLY, 0, c.size());
            m.order(ByteOrder.LITTLE_ENDIAN);
            ShortBuffer s = m.asShortBuffer();
            short[] out = new short[s.remaining()];
            s.get(out);
            return out;
        } finally {
            f.close();
        }
    }

    /** Stereo frames, interleaved, into the packed form. */
    public static void encode(short[] interleaved, OutputStream out) throws IOException {
        int frames = interleaved.length / 2;
        Bits w = new Bits(out);
        w.put(MAGIC, 32);
        w.put(frames, 32);
        int[] mid = new int[BLOCK], side = new int[BLOCK];
        int[][] history = new int[2][3];
        for (int start = 0; start < frames; start += BLOCK) {
            int n = Math.min(BLOCK, frames - start);
            for (int i = 0; i < n; i++) {
                int l = interleaved[2 * (start + i)], r = interleaved[2 * (start + i) + 1];
                mid[i] = (l + r) >> 1;
                side[i] = l - r;
            }
            channel(w, mid, n, history[0]);
            channel(w, side, n, history[1]);
        }
        w.flush();
    }

    /** The packed form back into stereo frames, interleaved. */
    public static short[] decode(InputStream in) throws IOException {
        Bits r = new Bits(in);
        if (r.get(32) != MAGIC) throw new IOException("not a packed recording");
        int frames = r.get(32);
        short[] out = new short[frames * 2];
        int[] mid = new int[BLOCK], side = new int[BLOCK];
        int[][] history = new int[2][3];
        for (int start = 0; start < frames; start += BLOCK) {
            int n = Math.min(BLOCK, frames - start);
            unchannel(r, mid, n, history[0]);
            unchannel(r, side, n, history[1]);
            for (int i = 0; i < n; i++) {
                int s = side[i];
                int sum = 2 * mid[i] + (s & 1);
                out[2 * (start + i)] = (short) ((sum + s) >> 1);
                out[2 * (start + i) + 1] = (short) ((sum - s) >> 1);
            }
        }
        return out;
    }

    /** The guess of each rule from the last three values: none, last, line, curve. */
    private static int guess(int order, int a, int b, int c) {
        switch (order) {
            case 0: return 0;
            case 1: return a;
            case 2: return 2 * a - b;
            default: return 3 * a - 3 * b + c;
        }
    }

    private static void channel(Bits w, int[] x, int n, int[] h) throws IOException {
        int best = 0;
        long bestCost = Long.MAX_VALUE;
        for (int order = 0; order < 4; order++) {
            long cost = 0;
            int a = h[0], b = h[1], c = h[2];
            for (int i = 0; i < n; i++) {
                cost += Math.abs(x[i] - guess(order, a, b, c));
                c = b; b = a; a = x[i];
            }
            if (cost < bestCost) { bestCost = cost; best = order; }
        }
        // the parameter that suits the average miss
        long mean = bestCost / Math.max(1, n);
        int k = 0;
        while (k < 30 && (1L << (k + 1)) <= mean) k++;
        w.put(best, 2);
        w.put(k, 5);
        int a = h[0], b = h[1], c = h[2];
        for (int i = 0; i < n; i++) {
            int miss = x[i] - guess(best, a, b, c);
            int z = (miss << 1) ^ (miss >> 31);
            int q = z >>> k;
            if (q < ESCAPE) {
                w.putOnes(q);
                w.put(0, 1);
                if (k > 0) w.put(z & ((1 << k) - 1), k);
            } else {
                w.putOnes(ESCAPE);
                w.put(z, 32);
            }
            c = b; b = a; a = x[i];
        }
        h[0] = a; h[1] = b; h[2] = c;
    }

    private static void unchannel(Bits r, int[] x, int n, int[] h) throws IOException {
        int order = r.get(2), k = r.get(5);
        int a = h[0], b = h[1], c = h[2];
        for (int i = 0; i < n; i++) {
            int q = r.countOnes(ESCAPE);
            int z;
            if (q < ESCAPE) {
                z = (q << k) | (k > 0 ? r.get(k) : 0);
            } else {
                z = r.get(32);
            }
            int miss = (z >>> 1) ^ -(z & 1);
            int v = guess(order, a, b, c) + miss;
            x[i] = v;
            c = b; b = a; a = v;
        }
        h[0] = a; h[1] = b; h[2] = c;
    }

    /** Bits in and out, most significant first. */
    private static final class Bits {
        private final OutputStream out;
        private final InputStream in;
        private long buffer;
        private int count;

        Bits(OutputStream out) { this.out = out; this.in = null; }

        Bits(InputStream in) { this.in = in; this.out = null; }

        void put(int value, int bits) throws IOException {
            if (bits == 32) { put(value >>> 16, 16); put(value & 0xFFFF, 16); return; }
            buffer = (buffer << bits) | (value & ((1L << bits) - 1));
            count += bits;
            while (count >= 8) {
                count -= 8;
                out.write((int) (buffer >>> count) & 0xFF);
            }
        }

        void putOnes(int n) throws IOException {
            while (n >= 16) { put(0xFFFF, 16); n -= 16; }
            if (n > 0) put((1 << n) - 1, n);
        }

        void flush() throws IOException {
            if (count > 0) put(0, 8 - count);
            out.flush();
        }

        int get(int bits) throws IOException {
            if (bits == 32) return (get(16) << 16) | get(16);
            while (count < bits) {
                int b = in.read();
                if (b < 0) throw new IOException("packed recording ends early");
                buffer = (buffer << 8) | b;
                count += 8;
            }
            count -= bits;
            return (int) (buffer >>> count) & ((1 << bits) - 1);
        }

        /** Counts ones up to a limit, eating the zero that ends them when there is one. */
        int countOnes(int limit) throws IOException {
            int n = 0;
            while (n < limit) {
                if (get(1) == 0) return n;
                n++;
            }
            return n;
        }
    }
}
