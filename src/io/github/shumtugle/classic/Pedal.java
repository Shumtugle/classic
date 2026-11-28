package io.github.shumtugle.classic;

import java.util.ArrayList;
import java.util.List;

/**
 * Pedals a score that has no pedalling of its own, the way a pianist would
 * for most music: the pedal changes with the harmony, read from the bass,
 * and changes late — it comes up as the new bass note sounds and goes down
 * again a moment after, so one harmony joins the next without blurring into
 * it. Where the harmony moves too fast the pedal stays up; where a melody
 * runs through many notes foreign to the harmony it goes down only part way.
 */
public final class Pedal {
    /** Notes closer together than this sound as one chord. */
    private static final double CHORD = 0.04;
    /** A harmony shorter than this is left unpedalled. */
    private static final double SHORTEST = 0.3;
    /** A harmony longer than this is pedalled afresh at its next bass note, so the melody does not pile up. */
    private static final double LONGEST = 3.0;
    /** How long after the new bass note the pedal goes back down. */
    private static final double CATCH = 0.08;
    /** How long before the new bass note the pedal comes up. */
    private static final double LIFT = 0.01;
    /** How long the last chord is held before the pedal comes up for good. */
    private static final double LAST = 1.0;
    private static final int FULL = 110, LIGHT = 62, UP = 0;

    /** Chord shapes, as pitch classes over a root: triads first, then sevenths. */
    private static final int[][] SHAPES = {
            {0, 4, 7}, {0, 3, 7}, {0, 3, 6}, {0, 4, 8}, {0, 5, 7},
            {0, 4, 7, 10}, {0, 3, 7, 10}, {0, 4, 7, 11}, {0, 3, 6, 10}, {0, 3, 6, 9}};
    private static final int TRIADS = 5;

    private Pedal() {
    }

    /** The score with pedalling added, or the same score if it already has pedalling. */
    public static Score auto(Score score) {
        if (score.hasPedal()) return score;
        List<double[]> pedal = plan(score);
        int n = score.size() + pedal.size();
        double[] time = new double[n];
        int[] kind = new int[n], a = new int[n], b = new int[n];
        int k = 0;
        for (int i = 0; i < score.size(); i++, k++) {
            time[k] = score.time[i];
            kind[k] = score.kind[i];
            a[k] = score.a[i];
            b[k] = score.b[i];
        }
        for (double[] p : pedal) {
            time[k] = p[0];
            kind[k] = Score.CONTROL;
            a[k] = 64;
            b[k++] = (int) p[1];
        }
        return Score.of(time, kind, a, b, n);
    }

    /** The pedal moves: pairs of time and position. */
    static List<double[]> plan(Score score) {
        // the onsets, gathered into chords
        List<double[]> onsets = new ArrayList<double[]>();
        double lastUp = 0;
        int lowest = 128;
        for (int i = 0; i < score.size(); i++) {
            if (score.kind[i] == Score.KEY_DOWN) {
                onsets.add(new double[]{score.time[i], score.a[i]});
                lowest = Math.min(lowest, score.a[i]);
            } else if (score.kind[i] == Score.KEY_UP) {
                lastUp = Math.max(lastUp, score.time[i]);
            }
        }
        List<double[]> moves = new ArrayList<double[]>();
        if (onsets.isEmpty()) return moves;
        // the bass is below middle C, or the lowest octave in use for music without one
        int split = lowest < 60 ? 60 : lowest + 12;

        // where the harmony changes, and the bass and upper pitch classes of each harmony
        List<Double> changes = new ArrayList<Double>();
        List<Integer> bassSets = new ArrayList<Integer>(), upperSets = new ArrayList<Integer>();
        int bass = 0, upper = 0;
        double since = -1;
        int i = 0;
        while (i < onsets.size()) {
            double start = onsets.get(i)[0];
            int chordBass = 0, chordUpper = 0;
            while (i < onsets.size() && onsets.get(i)[0] - start < CHORD) {
                int key = (int) onsets.get(i)[1];
                if (key < split) chordBass |= 1 << (key % 12);
                else chordUpper |= 1 << (key % 12);
                i++;
            }
            if (chordBass != 0) {
                boolean fresh = since < 0 || !fits(bass | chordBass) || start - since >= LONGEST;
                if (fresh) {
                    if (since >= 0) { bassSets.add(bass); upperSets.add(upper); }
                    changes.add(start);
                    since = start;
                    bass = chordBass;
                    upper = chordUpper;
                    continue;
                }
                bass |= chordBass;
            }
            upper |= chordUpper;
        }
        if (since >= 0) { bassSets.add(bass); upperSets.add(upper); }

        double end = lastUp + LAST;
        boolean down = false;
        for (int c = 0; c < changes.size(); c++) {
            double from = changes.get(c);
            double to = c + 1 < changes.size() ? changes.get(c + 1) : end;
            if (down) moves.add(new double[]{Math.max(from - LIFT, 0), UP});
            down = false;
            if (to - from < SHORTEST) continue;
            int foreign = Integer.bitCount(upperSets.get(c) & ~harmony(bassSets.get(c), upperSets.get(c)));
            double at = from + Math.min(CATCH, (to - from) / 3);
            moves.add(new double[]{at, foreign >= 3 ? LIGHT : FULL});
            down = true;
        }
        if (down) moves.add(new double[]{end, UP});
        return moves;
    }

    /** True if the pitch classes can belong to one chord; one or two of them must fit a triad. */
    static boolean fits(int set) {
        return harmony(set, 0) != 0;
    }

    /**
     * The pitch classes of the chord that holds the bass and agrees most with
     * the notes above it, or 0 if no chord shape holds the bass.
     */
    static int harmony(int bass, int upper) {
        int shapes = Integer.bitCount(bass) <= 2 ? TRIADS : SHAPES.length;
        int best = 0, agree = -1;
        for (int s = 0; s < shapes; s++) {
            for (int root = 0; root < 12; root++) {
                int chord = 0;
                for (int interval : SHAPES[s]) chord |= 1 << ((root + interval) % 12);
                if ((bass & ~chord) != 0) continue;
                int a = Integer.bitCount(upper & chord);
                if (a > agree) { agree = a; best = chord; }
            }
        }
        return best;
    }
}
