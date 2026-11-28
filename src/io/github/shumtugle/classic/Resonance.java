package io.github.shumtugle.classic;

import java.util.Random;

/**
 * The strings that nobody struck. With the dampers lifted every string of
 * the piano is free, and those whose partials meet the music start to sing
 * along: the halo a pianist hears when the pedal goes down. The answer of
 * all eighty-eight open strings is drawn once, each as a set of slowly dying
 * partials, and the sound is convolved with it while the pedal lets it in.
 * When the dampers fall the halo dies with them, almost at once.
 */
public final class Resonance {
    private static final int BLOCK = 1024;
    private static final double SECONDS = 4.0;
    private static final int LOWEST = 21, HIGHEST = 108;

    private final Convolver convolver;
    private final float amount;
    /** Per-frame factors for the halo to follow the dampers: quickly in, quickly out. */
    private final float rise, fall;
    private float open;

    /** @param amount loudness of the halo against the struck strings */
    public Resonance(int rate, float amount) {
        this.amount = amount;
        this.convolver = new Convolver(new float[][]{answer(rate, 2026)}, BLOCK);
        this.rise = (float) Math.exp(-1 / (0.03 * rate));
        this.fall = (float) Math.exp(-1 / (0.12 * rate));
    }

    /** The usual halo of a grand piano. */
    public static Resonance standard(int rate) {
        return new Resonance(rate, 0.035f);
    }

    /** Seconds the halo can ring after the music stops. */
    public double tail(int rate) {
        return convolver.seconds(rate);
    }

    /**
     * Adds the halo of the frames to themselves, in place.
     *
     * @param lifted how far the dampers are off the strings, 0 to 1, for these frames
     */
    public void process(float[] left, float[] right, int offset, int frames, float lifted) {
        Convolver c = convolver;
        float o = open;
        for (int i = offset; i < offset + frames; i++) {
            float k = lifted > o ? rise : fall;
            o = lifted + (o - lifted) * k;
            c.step(o * 0.5f * (left[i] + right[i]));
            float halo = amount * o * c.last(0);
            left[i] += halo;
            right[i] += halo;
        }
        open = o;
    }

    /** True while the halo may still be heard. */
    boolean ringing() {
        return open > 1e-3f;
    }

    /** The answer of all open strings to a tap on the soundboard, energy one. */
    static float[] answer(int rate, long seed) {
        int length = (int) (SECONDS * rate);
        float[] out = new float[length];
        Random random = new Random(seed);
        for (int key = LOWEST; key <= HIGHEST; key++) {
            double f0 = 440 * Math.pow(2, (key - 69) / 12.0);
            double x = (key - LOWEST) / (double) (HIGHEST - LOWEST);
            // long bass strings ring for many seconds, short treble ones briefly
            double t60 = 7.0 * Math.pow(1.0 / 7.0, x);
            // stiffer short strings stretch their partials more
            double stretch = 0.00005 + 0.0008 * x * x;
            // every string gets the same share of the halo, however long it rings
            double weight = 1.0 / Math.sqrt(Math.min(t60, SECONDS));
            for (int n = 1; n <= 12; n++) {
                double f = n * f0 * Math.sqrt(1 + stretch * n * n);
                if (f > 9000) break;
                double t = t60 / (1 + 0.35 * (n - 1));
                // the deepest partials boom rather than sing: keep them down
                double amp = weight / n * Math.min(1, f / 110);
                double decay = Math.exp(-6.9078 / (t * rate));
                double w = 2 * Math.PI * f / rate;
                // a rotating phasor: one multiply per frame instead of a sine
                double cr = Math.cos(w), ci = Math.sin(w);
                double phase = random.nextDouble() * 2 * Math.PI;
                double zr = amp * Math.cos(phase), zi = amp * Math.sin(phase);
                for (int i = 0; i < length; i++) {
                    out[i] += (float) zr;
                    double r = (zr * cr - zi * ci) * decay;
                    zi = (zr * ci + zi * cr) * decay;
                    zr = r;
                    if (i % 4096 == 4095 && zr * zr + zi * zi < 1e-14) break;
                }
            }
        }
        // free strings need a moment to be set going: no echo of the hammer's knock
        for (int i = 0; i < length; i++) {
            double swell = 1 - Math.exp(-i / (0.04 * rate));
            if (swell > 0.9999) break;
            out[i] *= (float) swell;
        }
        // the tail fades out before the cut, so the end is never heard
        int fade = rate / 4;
        for (int i = 0; i < fade; i++) out[length - 1 - i] *= i / (float) fade;
        double energy = 0;
        for (float v : out) energy += v * v;
        float scale = (float) (1 / Math.sqrt(energy));
        for (int i = 0; i < length; i++) out[i] *= scale;
        return out;
    }
}
