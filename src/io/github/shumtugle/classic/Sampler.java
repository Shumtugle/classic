package io.github.shumtugle.classic;

import java.nio.ShortBuffer;
import java.util.Random;

/**
 * Plays an instrument from key and pedal events, the way the mechanics of a
 * piano decide when a string stops: a string sounds while its key is down,
 * and after that while the sustain pedal holds its damper off. The pedal is
 * read as a position, not a switch, so half pedalling only partly damps.
 * When a damper lands it is heard, and so are the pedal going down and up.
 * Calls come from one thread: the one that renders.
 */
public final class Sampler {
    private static final int MAX_VOICES = 160;
    private static final int STEP = 32;
    private static final float SILENT = 1e-4f;
    private static final float RESTRIKE_SECONDS = 0.25f;
    private static final float DAMPER_VELOCITY_TRACK = 0.82f;

    private final Instrument instrument;
    private final int rate;
    private final Voice[] voices = new Voice[MAX_VOICES];
    private final boolean[] keyDown = new boolean[128];
    private final Random random = new Random(1);
    private int active;
    private long clock;
    private int pedal, soft;
    private boolean pedalHeld;

    public Sampler(Instrument instrument, int rate) {
        this.instrument = instrument;
        this.rate = rate;
        for (int i = 0; i < MAX_VOICES; i++) voices[i] = new Voice();
    }

    public void keyDown(int key, int velocity) {
        if (velocity <= 0) { keyUp(key); return; }
        int played = soft >= 64 ? Math.max(1, Math.round(velocity * 0.8f)) : velocity;
        Instrument.Zone zone = instrument.zone(key, played);
        if (zone == null) return;
        for (int i = 0; i < active; i++) {
            Voice v = voices[i];
            if (v.zone != null && v.key == key) v.choked = true;
        }
        Voice v = take();
        float x = played / 127f;
        float track = instrument.velocityTrack;
        v.start(zone.sample, ratio(key, zone), zone.gain * ((1 - track) + track * x * x) * (soft >= 64 ? 0.85f : 1f));
        v.zone = zone;
        v.key = key;
        v.velocity = played;
        v.since = clock;
        keyDown[key & 0x7F] = true;
    }

    public void keyUp(int key) {
        keyDown[key & 0x7F] = false;
        for (int i = 0; i < active; i++) {
            Voice v = voices[i];
            if (v.zone != null && v.key == key && !v.released) v.released = true;
        }
    }

    public void control(int controller, int value) {
        if (controller == 64) {
            boolean held = value >= 64;
            if (held != pedalHeld) {
                Instrument.Noise[] set = held ? instrument.pedalDown : instrument.pedalUp;
                if (set.length > 0) {
                    Instrument.Noise n = set[random.nextInt(set.length)];
                    take().start(n.sample, instrument.rate / (double) rate, n.gain);
                }
                pedalHeld = held;
            }
            pedal = value;
        } else if (controller == 67) {
            soft = value;
        } else if (controller == 120 || controller == 123) {
            for (int k = 0; k < 128; k++) keyUp(k);
            if (controller == 120) active = 0;
        }
    }

    /** How many voices sound right now. */
    public int voices() {
        return active;
    }

    /** True while anything still sounds. */
    public boolean sounding() {
        return active > 0;
    }

    /** Adds the sound of the next frames into the two channels. */
    public void render(float[] left, float[] right, int offset, int frames) {
        int done = 0;
        while (done < frames) {
            int n = Math.min(STEP, frames - done);
            float lifted = lifted();
            for (int i = 0; i < active; ) {
                Voice v = voices[i];
                v.fall = fall(v, lifted);
                if (v.zone != null && v.released && v.zone.damped && lifted < 0.5f && !v.damperHeard) {
                    v.damperHeard = true;
                    damperNoise(v);
                }
                if (v.mix(left, right, offset + done, n) && v.envelope > SILENT) {
                    i++;
                } else {
                    voices[i] = voices[--active];
                    voices[active] = v;
                }
            }
            done += n;
            clock += n;
        }
    }

    /** How far the dampers are lifted by the pedal: 0 resting, 1 fully off the strings. */
    private float lifted() {
        float x = (pedal - 30) / 70f;
        if (x <= 0) return 0;
        if (x >= 1) return 1;
        return x * x * (3 - 2 * x);
    }

    /** The per-frame factor by which a voice fades in the next step. */
    private float fall(Voice v, float lifted) {
        double dbPerSecond;
        if (v.zone == null) dbPerSecond = 0;
        else if (v.choked) dbPerSecond = 60 / RESTRIKE_SECONDS;
        else if (!v.released) dbPerSecond = 0;
        else if (!v.zone.damped) dbPerSecond = 60 / v.zone.release;
        else {
            float open = 1 - lifted;
            dbPerSecond = 60 / v.zone.release * open * open;
        }
        return (float) Math.pow(10, -dbPerSecond / 20 / rate);
    }

    private void damperNoise(Voice struck) {
        Instrument.Noise n = instrument.damper(struck.key);
        // never steal a voice from under the loop that is rendering it
        if (n == null || active >= MAX_VOICES) return;
        float x = struck.velocity / 127f;
        float level = (1 - DAMPER_VELOCITY_TRACK) + DAMPER_VELOCITY_TRACK * x * x;
        float held = (clock - struck.since) / (float) rate;
        float fade = Instrument.decibels(-Math.min(40f, instrument.damperFade * held));
        take().start(n.sample, instrument.rate / (double) rate, n.gain * level * fade);
    }

    private double ratio(int key, Instrument.Zone zone) {
        double semitones = key - zone.center + zone.cents / 100.0;
        return Math.pow(2, semitones / 12) * instrument.rate / rate;
    }

    /** A free voice, or the quietest released one when all are busy. */
    private Voice take() {
        if (active < MAX_VOICES) {
            Voice v = voices[active++];
            v.reset();
            return v;
        }
        int victim = 0;
        float lowest = Float.MAX_VALUE;
        for (int i = 0; i < active; i++) {
            Voice v = voices[i];
            float score = v.envelope * v.gain * (v.released || v.zone == null ? 1 : 8);
            if (score < lowest) { lowest = score; victim = i; }
        }
        Voice v = voices[victim];
        v.reset();
        return v;
    }

    private static final class Voice {
        Instrument.Zone zone;
        ShortBuffer data;
        int frames, key, velocity;
        long since;
        double position, step;
        float gain, envelope, fall;
        boolean released, choked, damperHeard;

        void reset() {
            zone = null;
            data = null;
            released = choked = damperHeard = false;
            key = -1;
        }

        void start(Instrument.Sample sample, double step, float gain) {
            this.data = sample.data;
            this.frames = sample.frames;
            this.step = step;
            this.gain = gain;
            this.position = 0;
            this.envelope = 1;
            this.fall = 1;
        }

        /** Adds this voice; false once its recording has run out. */
        boolean mix(float[] left, float[] right, int at, int n) {
            ShortBuffer d = data;
            double p = position;
            float e = envelope, f = fall, g = gain * (1f / 32768f);
            int last = frames - 3;
            for (int i = 0; i < n; i++) {
                int k = (int) p;
                if (k >= last) { position = p; envelope = e; return false; }
                float t = (float) (p - k);
                int j = k * 2;
                float l0 = k > 0 ? d.get(j - 2) : 0, l1 = d.get(j), l2 = d.get(j + 2), l3 = d.get(j + 4);
                float r0 = k > 0 ? d.get(j - 1) : 0, r1 = d.get(j + 1), r2 = d.get(j + 3), r3 = d.get(j + 5);
                float a = g * e;
                left[at + i] += a * hermite(l0, l1, l2, l3, t);
                right[at + i] += a * hermite(r0, r1, r2, r3, t);
                p += step;
                e *= f;
            }
            position = p;
            envelope = e;
            return true;
        }

        private static float hermite(float y0, float y1, float y2, float y3, float t) {
            float c1 = 0.5f * (y2 - y0);
            float c2 = y0 - 2.5f * y1 + 2f * y2 - 0.5f * y3;
            float c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2);
            return ((c3 * t + c2) * t + c1) * t + y1;
        }
    }
}
