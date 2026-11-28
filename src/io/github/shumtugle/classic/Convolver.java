package io.github.shumtugle.classic;

import java.util.Arrays;

/**
 * Convolves one channel of sound with an answer of one or more channels, in
 * blocks: the answer is cut into parts the size of a block, each part is
 * kept as a spectrum, and every new block of input meets all of them at
 * once. The cost per frame stays the same however long the answer is; the
 * output comes one block late.
 */
final class Convolver {
    final int block;
    private final Fft fft;
    private final int parts, channels;
    /** Spectra of the answer, bins 0 to block only: [channel][part][bin]. */
    private final float[][][] answerRe, answerIm;
    /** Spectra of past input blocks, the newest at {@link #newest}. */
    private final float[][] pastRe, pastIm;
    private int newest;
    private final float[] input;
    private final float[][] output;
    private final float[] re, im, sumRe, sumIm;
    private int fill;
    private final float[] lastValues;

    Convolver(float[][] answer, int block) {
        this.block = block;
        this.channels = answer.length;
        this.fft = new Fft(block * 2);
        int length = answer[0].length;
        parts = (length + block - 1) / block;
        re = new float[block * 2];
        im = new float[block * 2];
        sumRe = new float[block + 1];
        sumIm = new float[block + 1];
        answerRe = new float[channels][parts][block + 1];
        answerIm = new float[channels][parts][block + 1];
        for (int c = 0; c < channels; c++) {
            for (int p = 0; p < parts; p++) {
                Arrays.fill(re, 0);
                Arrays.fill(im, 0);
                for (int i = 0; i < block && p * block + i < length; i++) re[i] = answer[c][p * block + i];
                fft.transform(re, im, false);
                System.arraycopy(re, 0, answerRe[c][p], 0, block + 1);
                System.arraycopy(im, 0, answerIm[c][p], 0, block + 1);
            }
        }
        pastRe = new float[parts][block + 1];
        pastIm = new float[parts][block + 1];
        input = new float[block * 2];
        output = new float[channels][block];
        lastValues = new float[channels];
    }

    /** Seconds of answer at a rate. */
    double seconds(int rate) {
        return parts * block / (double) rate;
    }

    /** The output of a channel for the frame given to the last {@link #step}. */
    float last(int channel) {
        return lastValues[channel];
    }

    /** Takes one frame and leaves the output of every channel in {@link #last}. */
    void step(float x) {
        for (int c = 0; c < channels; c++) lastValues[c] = output[c][fill];
        input[block + fill] = x;
        if (++fill == block) {
            convolve();
            fill = 0;
        }
    }

    private void convolve() {
        // overlap-save: the transform sees the previous block and this one
        System.arraycopy(input, 0, re, 0, block * 2);
        Arrays.fill(im, 0);
        fft.transform(re, im, false);
        newest = (newest + parts - 1) % parts;
        System.arraycopy(re, 0, pastRe[newest], 0, block + 1);
        System.arraycopy(im, 0, pastIm[newest], 0, block + 1);
        System.arraycopy(input, block, input, 0, block);

        int n = block * 2;
        float scale = 1f / n;
        for (int c = 0; c < channels; c++) {
            Arrays.fill(sumRe, 0);
            Arrays.fill(sumIm, 0);
            for (int p = 0; p < parts; p++) {
                float[] xr = pastRe[(newest + p) % parts], xi = pastIm[(newest + p) % parts];
                float[] hr = answerRe[c][p], hi = answerIm[c][p];
                for (int k = 0; k <= block; k++) {
                    sumRe[k] += xr[k] * hr[k] - xi[k] * hi[k];
                    sumIm[k] += xr[k] * hi[k] + xi[k] * hr[k];
                }
            }
            for (int k = 0; k <= block; k++) { re[k] = sumRe[k]; im[k] = sumIm[k]; }
            for (int k = 1; k < block; k++) { re[n - k] = sumRe[k]; im[n - k] = -sumIm[k]; }
            fft.transform(re, im, true);
            for (int i = 0; i < block; i++) output[c][i] = re[block + i] * scale;
        }
    }
}
