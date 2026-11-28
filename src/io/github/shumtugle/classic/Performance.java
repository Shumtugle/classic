package io.github.shumtugle.classic;

/**
 * A score played on an instrument in a hall, rendered block by block on
 * demand: whoever owns the audio output asks for the next frames and gets
 * them. Events land on their exact frame, not on block edges. The end comes
 * after the last string and the last echo have died away.
 */
public final class Performance {
    private static final float LIMIT = 0.89f;

    private final Score score;
    private final Sampler sampler;
    private final Hall hall;
    private final Resonance resonance;
    private final int rate;
    private final float master;
    private int next;
    private long frame;
    private long silentSince = -1;
    private int mostVoices;

    /** The usual setup: the strings sing along under the pedal. */
    public Performance(Score score, Instrument instrument, int rate, Hall hall, float master) {
        this(score, instrument, rate, hall, Resonance.standard(rate), master);
    }

    /**
     * @param hall      the room, or null for the bare instrument
     * @param resonance the open strings under the pedal, or null for none
     * @param master    overall loudness before the limiter
     */
    public Performance(Score score, Instrument instrument, int rate, Hall hall, Resonance resonance, float master) {
        this.score = score;
        this.sampler = new Sampler(instrument, rate);
        this.hall = hall;
        this.resonance = resonance;
        this.rate = rate;
        this.master = master;
    }

    /** The most voices that sounded at once so far. */
    public int mostVoices() {
        return mostVoices;
    }

    /** Seconds played so far. */
    public double position() {
        return frame / (double) rate;
    }

    /**
     * Fills the two channels with the next frames, overwriting them.
     * Returns how many frames were filled; fewer than asked only at the end.
     */
    public int render(float[] left, float[] right, int frames) {
        java.util.Arrays.fill(left, 0, frames, 0f);
        java.util.Arrays.fill(right, 0, frames, 0f);
        int done = 0;
        while (done < frames) {
            while (next < score.size() && (long) Math.floor(score.time[next] * rate) <= frame) apply(next++);
            long rest = remaining();
            if (rest == 0) break;
            int span = (int) Math.min(frames - done, rest);
            if (next < score.size()) {
                long until = (long) Math.floor(score.time[next] * rate) - frame;
                span = (int) Math.max(1, Math.min(span, until));
            }
            sampler.render(left, right, done, span);
            if (resonance != null) resonance.process(left, right, done, span, sampler.lifted());
            mostVoices = Math.max(mostVoices, sampler.voices());
            done += span;
            frame += span;
        }
        if (hall != null) hall.process(left, right, 0, done);
        for (int i = 0; i < done; i++) {
            left[i] = limit(left[i] * master);
            right[i] = limit(right[i] * master);
        }
        return done;
    }

    /** Frames still to play: unbounded while anything sounds, then the last echo, then none. */
    private long remaining() {
        if (next < score.size() || sampler.sounding()) { silentSince = -1; return Long.MAX_VALUE; }
        if (silentSince < 0) silentSince = frame;
        double ring = Math.max(hall == null ? 0.05 : hall.tail(), resonance != null && resonance.ringing() ? resonance.tail(rate) : 0);
        return Math.max(0, (long) (ring * rate) - (frame - silentSince));
    }

    private void apply(int i) {
        int kind = score.kind[i];
        if (kind == Score.KEY_DOWN) sampler.keyDown(score.a[i], score.b[i]);
        else if (kind == Score.KEY_UP) sampler.keyUp(score.a[i]);
        else sampler.control(score.a[i], score.b[i]);
    }

    /** Leaves quiet sound alone and bends only the loudest peaks under full scale. */
    private static float limit(float x) {
        float a = Math.abs(x);
        if (a <= LIMIT) return x;
        float over = (a - LIMIT) / (1 - LIMIT);
        float bent = LIMIT + (1 - LIMIT) * (over / (1 + over));
        return x < 0 ? -bent : bent;
    }
}
