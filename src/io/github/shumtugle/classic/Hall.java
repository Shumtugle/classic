package io.github.shumtugle.classic;

import java.util.Random;

/**
 * The room around the instrument. Its echo is drawn once, the way a hall
 * answers a single clap: a few early reflections off the nearest walls, then
 * a dense tail that dies away, the high notes sooner than the low ones. The
 * sound is then convolved with that answer in blocks, so the cost stays the
 * same whatever the length of the tail.
 *
 * The answer reaches the listener one block late, which works as the small
 * pause before a real hall replies.
 */
public final class Hall {
    /** Frames per block; also the delay of the echo. */
    public static final int BLOCK = 1024;

    private static final double[] BAND_HZ = {63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    /** How long each band takes to die away, relative to the middle of the range. */
    private static final double[] BAND_DECAY = {1.30, 1.25, 1.15, 1.05, 1.00, 0.90, 0.70, 0.50, 0.30};

    private final int rate;
    private final float wet;
    private final Fft fft = new Fft(BLOCK * 2);
    private final int parts;
    /** Spectra of the answer, part by part, bins 0 to BLOCK only: [channel][part][bin]. */
    private final float[][][] answerRe, answerIm;
    /** Spectra of past input blocks, the newest at {@link #newest}. */
    private final float[][] pastRe, pastIm;
    private int newest;
    private final float[] input = new float[BLOCK * 2];
    private final float[] outLeft = new float[BLOCK], outRight = new float[BLOCK];
    private final float[] re = new float[BLOCK * 2], im = new float[BLOCK * 2];
    private final float[] sumRe = new float[BLOCK + 1], sumIm = new float[BLOCK + 1];
    private int fill;

    /** A hall as it would sound from good seats: the echo stays behind the instrument. The default. */
    public static Hall natural(int rate) {
        return new Hall(rate, 2.0, 0.32f);
    }

    /** A large, generous hall for mood: the echo twice as loud and a little longer. */
    public static Hall grand(int rate) {
        return new Hall(rate, 2.4, 0.7f);
    }

    /**
     * @param seconds how long the middle of the range takes to fall by 60 dB
     * @param wet     loudness of the echo against the dry sound
     */
    public Hall(int rate, double seconds, float wet) {
        this.rate = rate;
        this.wet = wet;
        float[][] answer = answer(rate, seconds, 2026);
        int length = answer[0].length;
        parts = (length + BLOCK - 1) / BLOCK;
        answerRe = new float[2][parts][BLOCK + 1];
        answerIm = new float[2][parts][BLOCK + 1];
        for (int c = 0; c < 2; c++) {
            for (int p = 0; p < parts; p++) {
                java.util.Arrays.fill(re, 0);
                java.util.Arrays.fill(im, 0);
                for (int i = 0; i < BLOCK && p * BLOCK + i < length; i++) re[i] = answer[c][p * BLOCK + i];
                fft.transform(re, im, false);
                System.arraycopy(re, 0, answerRe[c][p], 0, BLOCK + 1);
                System.arraycopy(im, 0, answerIm[c][p], 0, BLOCK + 1);
            }
        }
        pastRe = new float[parts][BLOCK + 1];
        pastIm = new float[parts][BLOCK + 1];
    }

    /** Seconds the echo keeps sounding after the music stops. */
    public double tail() {
        return parts * BLOCK / (double) rate;
    }

    /** Adds the echo of the frames to themselves, in place. */
    public void process(float[] left, float[] right, int offset, int frames) {
        for (int i = 0; i < frames; i++) {
            int at = offset + i;
            input[BLOCK + fill] = 0.5f * (left[at] + right[at]);
            float l = outLeft[fill], r = outRight[fill];
            left[at] += wet * l;
            right[at] += wet * r;
            if (++fill == BLOCK) {
                convolve();
                fill = 0;
            }
        }
    }

    private void convolve() {
        // overlap-save: the transform sees the previous block and this one
        System.arraycopy(input, 0, re, 0, BLOCK * 2);
        java.util.Arrays.fill(im, 0);
        fft.transform(re, im, false);
        newest = (newest + parts - 1) % parts;
        System.arraycopy(re, 0, pastRe[newest], 0, BLOCK + 1);
        System.arraycopy(im, 0, pastIm[newest], 0, BLOCK + 1);
        System.arraycopy(input, BLOCK, input, 0, BLOCK);

        for (int c = 0; c < 2; c++) {
            java.util.Arrays.fill(sumRe, 0);
            java.util.Arrays.fill(sumIm, 0);
            for (int p = 0; p < parts; p++) {
                float[] xr = pastRe[(newest + p) % parts], xi = pastIm[(newest + p) % parts];
                float[] hr = answerRe[c][p], hi = answerIm[c][p];
                for (int k = 0; k <= BLOCK; k++) {
                    sumRe[k] += xr[k] * hr[k] - xi[k] * hi[k];
                    sumIm[k] += xr[k] * hi[k] + xi[k] * hr[k];
                }
            }
            int n = BLOCK * 2;
            for (int k = 0; k <= BLOCK; k++) { re[k] = sumRe[k]; im[k] = sumIm[k]; }
            for (int k = 1; k < BLOCK; k++) { re[n - k] = sumRe[k]; im[n - k] = -sumIm[k]; }
            fft.transform(re, im, true);
            float[] out = c == 0 ? outLeft : outRight;
            float scale = 1f / n;
            for (int i = 0; i < BLOCK; i++) out[i] = re[BLOCK + i] * scale;
        }
    }

    /** Draws the answer of the hall to a clap, two channels, energy one per channel. */
    static float[][] answer(int rate, double seconds, long seed) {
        double longest = seconds * BAND_DECAY[0];
        int length = (int) (longest * 1.05 * rate);
        int size = 1024, hop = size / 2;
        Fft f = new Fft(size);
        float[] window = new float[size];
        for (int i = 0; i < size; i++) window[i] = (float) Math.sin(Math.PI * (i + 0.5) / size);
        double[] decay = new double[size / 2 + 1];
        double[] colour = new double[size / 2 + 1];
        for (int k = 0; k <= size / 2; k++) {
            double hz = Math.max(1, k * (double) rate / size);
            decay[k] = seconds * bandDecay(hz);
            double air = 1 / Math.sqrt(1 + Math.pow(hz / 9000, 2));
            double rumble = hz < 40 ? hz / 40 : 1;
            colour[k] = air * rumble;
        }
        float[][] out = new float[2][length + size];
        Random random = new Random(seed);
        float[] r = new float[size], i = new float[size];
        for (int c = 0; c < 2; c++) {
            for (int start = 0; start < length; start += hop) {
                double t = (start + hop) / (double) rate;
                double swell = 1 - Math.exp(-t / 0.030);
                java.util.Arrays.fill(r, 0);
                java.util.Arrays.fill(i, 0);
                for (int k = 1; k < size / 2; k++) {
                    double level = swell * colour[k] * Math.exp(-6.9078 * t / decay[k]);
                    double phase = random.nextDouble() * 2 * Math.PI;
                    r[k] = (float) (level * Math.cos(phase));
                    i[k] = (float) (level * Math.sin(phase));
                    r[size - k] = r[k];
                    i[size - k] = -i[k];
                }
                f.transform(r, i, true);
                for (int n = 0; n < size; n++) out[c][start + n] += r[n] * window[n];
            }
        }
        // early reflections off the nearest walls, a little different in each ear
        double[] ms = {9, 14, 19, 26, 31, 38, 45, 53, 62, 74};
        for (int c = 0; c < 2; c++) {
            double spread = c == 0 ? 1.0 : 1.09;
            double energy = 0;
            for (int n = 0; n < length; n++) energy += out[c][n] * out[c][n];
            float unit = (float) Math.sqrt(energy / length) * 18;
            for (int e = 0; e < ms.length; e++) {
                int at = (int) (ms[e] * spread * rate / 1000);
                float g = unit * (float) (0.85 * Math.pow(0.86, e)) * ((e + c) % 3 == 0 ? -1 : 1);
                out[c][at] += 0.5f * g;
                out[c][at - 1] += 0.25f * g;
                out[c][at + 1] += 0.25f * g;
            }
        }
        float[][] answer = new float[2][length];
        for (int c = 0; c < 2; c++) {
            double energy = 0;
            for (int n = 0; n < length; n++) energy += out[c][n] * out[c][n];
            float scale = (float) (1 / Math.sqrt(energy));
            for (int n = 0; n < length; n++) answer[c][n] = out[c][n] * scale;
        }
        return answer;
    }

    private static double bandDecay(double hz) {
        if (hz <= BAND_HZ[0]) return BAND_DECAY[0];
        for (int b = 1; b < BAND_HZ.length; b++) {
            if (hz <= BAND_HZ[b]) {
                double x = Math.log(hz / BAND_HZ[b - 1]) / Math.log(BAND_HZ[b] / BAND_HZ[b - 1]);
                return BAND_DECAY[b - 1] + x * (BAND_DECAY[b] - BAND_DECAY[b - 1]);
            }
        }
        return BAND_DECAY[BAND_DECAY.length - 1];
    }
}
