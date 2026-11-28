package io.github.shumtugle.classic;

/**
 * A score played on an instrument in a hall, rendered block by block on
 * demand: whoever owns the audio output asks for the next frames and gets
 * them. Events land on their exact frame, not on block edges. The end is
 * known before playing: the last event of the score, then time for the room
 * to answer, the last two seconds fading out whatever still rings.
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
    private final long end;
    private static final double FADE = 2.0;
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
        this.end = (long) (duration(score, hall) * rate);
    }

    /** The usual overall loudness. */
    public static final float MASTER = 0.7f;

    /**
     * The overall loudness that brings a score near a target loudness, so
     * pieces played one after another sound equally loud; -20 suits music
     * listened to on its own.
     */
    public static float master(Score score, double targetLoudness) {
        double g = Math.pow(10, (targetLoudness - score.loudness()) / 20);
        return (float) Math.max(0.2, Math.min(3.0, MASTER * g));
    }

    /** Seconds from the start to the very end, known before playing: the music, then the room. */
    public static double duration(Score score, Hall hall) {
        return score.length + Math.max(3.0, (hall == null ? 0 : hall.tail()) + 0.5);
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
        long fadeFrom = end - (long) (FADE * rate);
        long first = frame - done;
        for (int i = 0; i < done; i++) {
            float g = master;
            long at = first + i;
            if (at >= fadeFrom) {
                float x = (float) (end - at) / (float) (end - fadeFrom);
                g *= x * x;
            }
            left[i] = limit(left[i] * g);
            right[i] = limit(right[i] * g);
        }
        return done;
    }

    /** Frames still to play. */
    private long remaining() {
        return Math.max(0, end - frame);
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
