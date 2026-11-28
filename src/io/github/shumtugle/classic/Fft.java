package io.github.shumtugle.classic;

/** An in-place complex fast Fourier transform of one fixed power-of-two size. */
final class Fft {
    final int size;
    private final int[] reversed;
    private final float[] cos, sin;

    Fft(int size) {
        if (Integer.bitCount(size) != 1) throw new IllegalArgumentException("size must be a power of two");
        this.size = size;
        int bits = Integer.numberOfTrailingZeros(size);
        reversed = new int[size];
        for (int i = 0; i < size; i++) reversed[i] = Integer.reverse(i) >>> (32 - bits);
        cos = new float[size / 2];
        sin = new float[size / 2];
        for (int i = 0; i < size / 2; i++) {
            cos[i] = (float) Math.cos(2 * Math.PI * i / size);
            sin[i] = (float) Math.sin(2 * Math.PI * i / size);
        }
    }

    /** Forward when inverse is false; the inverse is not scaled. */
    void transform(float[] re, float[] im, boolean inverse) {
        int n = size;
        for (int i = 0; i < n; i++) {
            int j = reversed[i];
            if (j > i) {
                float t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        float sign = inverse ? 1 : -1;
        for (int half = 1; half < n; half <<= 1) {
            int stride = n / (half * 2);
            for (int start = 0; start < n; start += half * 2) {
                for (int k = 0; k < half; k++) {
                    float wr = cos[k * stride], wi = sign * sin[k * stride];
                    int a = start + k, b = a + half;
                    float xr = re[b] * wr - im[b] * wi;
                    float xi = re[b] * wi + im[b] * wr;
                    re[b] = re[a] - xr;
                    im[b] = im[a] - xi;
                    re[a] += xr;
                    im[a] += xi;
                }
            }
        }
    }
}
