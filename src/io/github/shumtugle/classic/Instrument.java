package io.github.shumtugle.classic;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.RandomAccessFile;
import java.nio.ByteOrder;
import java.nio.MappedByteBuffer;
import java.nio.ShortBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;

/**
 * A sampled instrument as it lies in its folder: a short text describing
 * which recording sounds for which key and how hard it is struck, and the
 * recordings themselves as raw 16-bit stereo. The recordings are mapped from
 * the files rather than read, so a large piano costs little memory until
 * its keys are played.
 */
public final class Instrument {
    public static final String MANIFEST = "instrument.txt";

    /** A recording held in memory or mapped from its file, stereo interleaved. */
    public static final class Sample {
        final ShortBuffer data;
        final int frames;

        Sample(ShortBuffer data) {
            this.data = data;
            this.frames = data.limit() / 2;
        }
    }

    /** One recording that sounds for a range of keys and velocities. */
    public static final class Zone {
        final int lowKey, highKey, center, lowVelocity, highVelocity;
        final float cents, gain;
        /** False for the top strings, which have no dampers. */
        final boolean damped;
        /** Seconds for a struck string to fall silent once its damper is down. */
        final float release;
        final Sample sample;

        Zone(int lowKey, int highKey, int center, int lowVelocity, int highVelocity,
             float cents, float gain, boolean damped, float release, Sample sample) {
            this.lowKey = lowKey;
            this.highKey = highKey;
            this.center = center;
            this.lowVelocity = lowVelocity;
            this.highVelocity = highVelocity;
            this.cents = cents;
            this.gain = gain;
            this.damped = damped;
            this.release = release;
            this.sample = sample;
        }
    }

    /** A mechanical sound: the damper landing on a string, the pedal going down or up. */
    public static final class Noise {
        final int key;
        final float gain;
        final Sample sample;

        Noise(int key, float gain, Sample sample) {
            this.key = key;
            this.gain = gain;
            this.sample = sample;
        }
    }

    public final int rate;
    /** How much of the loudness comes from velocity on top of the recording itself, 0 to 1. */
    public final float velocityTrack;
    /** How much quieter the damper noise gets per second the key was held, in decibels. */
    public final float damperFade;
    final Zone[] zones;
    final Noise[] dampers, pedalDown, pedalUp;
    private final Zone[][] byKey = new Zone[128][];

    private Instrument(int rate, float velocityTrack, float damperFade, List<Zone> zones,
                       List<Noise> dampers, List<Noise> down, List<Noise> up) {
        this.rate = rate;
        this.velocityTrack = velocityTrack;
        this.damperFade = damperFade;
        this.zones = zones.toArray(new Zone[0]);
        this.dampers = dampers.toArray(new Noise[0]);
        this.pedalDown = down.toArray(new Noise[0]);
        this.pedalUp = up.toArray(new Noise[0]);
        for (int key = 0; key < 128; key++) {
            List<Zone> here = new ArrayList<Zone>();
            for (Zone z : this.zones) if (key >= z.lowKey && key <= z.highKey) here.add(z);
            byKey[key] = here.toArray(new Zone[0]);
        }
    }

    /** The recording for a key at a velocity, or null if the instrument has none. */
    Zone zone(int key, int velocity) {
        Zone[] here = byKey[key & 0x7F];
        Zone nearest = null;
        int distance = Integer.MAX_VALUE;
        for (Zone z : here) {
            if (velocity >= z.lowVelocity && velocity <= z.highVelocity) return z;
            int d = velocity < z.lowVelocity ? z.lowVelocity - velocity : velocity - z.highVelocity;
            if (d < distance) { distance = d; nearest = z; }
        }
        return nearest;
    }

    Noise damper(int key) {
        Noise nearest = null;
        int distance = Integer.MAX_VALUE;
        for (Noise n : dampers) {
            int d = Math.abs(n.key - key);
            if (d < distance) { distance = d; nearest = n; }
        }
        return nearest;
    }

    /**
     * Opens an instrument folder. Lines of its description:
     * <pre>
     * rate 48000
     * velocity-track 0.73
     * damper-fade 2
     * zone LOWKEY HIGHKEY CENTER LOWVEL HIGHVEL CENTS GAIN_DB DAMPED RELEASE_S FILE
     * damper KEY GAIN_DB FILE
     * pedal-down GAIN_DB FILE
     * pedal-up GAIN_DB FILE
     * </pre>
     */
    public static Instrument open(File folder) throws IOException {
        int rate = 48000;
        float track = 0, fade = 0;
        List<Zone> zones = new ArrayList<Zone>();
        List<Noise> dampers = new ArrayList<Noise>(), down = new ArrayList<Noise>(), up = new ArrayList<Noise>();
        BufferedReader in = new BufferedReader(new InputStreamReader(
                new FileInputStream(new File(folder, MANIFEST)), "UTF-8"));
        try {
            for (String line; (line = in.readLine()) != null; ) {
                line = line.trim();
                if (line.isEmpty() || line.startsWith("#")) continue;
                String[] w = line.split("\\s+");
                if (w[0].equals("rate")) rate = Integer.parseInt(w[1]);
                else if (w[0].equals("velocity-track")) track = Float.parseFloat(w[1]);
                else if (w[0].equals("damper-fade")) fade = Float.parseFloat(w[1]);
                else if (w[0].equals("zone")) zones.add(new Zone(
                        Integer.parseInt(w[1]), Integer.parseInt(w[2]), Integer.parseInt(w[3]),
                        Integer.parseInt(w[4]), Integer.parseInt(w[5]), Float.parseFloat(w[6]),
                        decibels(Float.parseFloat(w[7])), w[8].equals("1"), Float.parseFloat(w[9]),
                        map(new File(folder, w[10]))));
                else if (w[0].equals("damper")) dampers.add(new Noise(Integer.parseInt(w[1]),
                        decibels(Float.parseFloat(w[2])), map(new File(folder, w[3]))));
                else if (w[0].equals("pedal-down")) down.add(new Noise(-1,
                        decibels(Float.parseFloat(w[1])), map(new File(folder, w[2]))));
                else if (w[0].equals("pedal-up")) up.add(new Noise(-1,
                        decibels(Float.parseFloat(w[1])), map(new File(folder, w[2]))));
            }
        } finally {
            in.close();
        }
        if (zones.isEmpty()) throw new IOException("instrument has no recordings");
        return new Instrument(rate, track, fade, zones, dampers, down, up);
    }

    static float decibels(float db) {
        return (float) Math.pow(10, db / 20);
    }

    private static Sample map(File file) throws IOException {
        RandomAccessFile raf = new RandomAccessFile(file, "r");
        try {
            FileChannel channel = raf.getChannel();
            MappedByteBuffer bytes = channel.map(FileChannel.MapMode.READ_ONLY, 0, channel.size());
            bytes.order(ByteOrder.LITTLE_ENDIAN);
            return new Sample(bytes.asShortBuffer());
        } finally {
            raf.close();
        }
    }
}
