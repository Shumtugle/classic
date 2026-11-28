package io.github.shumtugle.classic.android;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;

import io.github.shumtugle.classic.Hall;
import io.github.shumtugle.classic.Instrument;
import io.github.shumtugle.classic.Pedal;
import io.github.shumtugle.classic.Performance;
import io.github.shumtugle.classic.Resonance;
import io.github.shumtugle.classic.Score;

/**
 * Plays a score through the phone's audio output on a thread of its own.
 * Everything heavy — drawing the hall and the strings, opening the stream —
 * happens on that thread, so {@link #play} returns at once and may be called
 * from the main thread. One player plays one score once; for another score,
 * or to start again, make a new player.
 */
public final class ClassicPlayer {
    /** Called on the audio thread; hand over to the main thread yourself if you touch views. */
    public interface Listener {
        /** The last echo has died away, or playing failed. */
        void onEnd(boolean failed);
    }

    /** Which room the piano stands in. */
    public enum Room { NONE, NATURAL, GRAND }

    private static final int BLOCK = 512;

    private final Instrument instrument;
    private final Score score;
    private final Room room;
    private final boolean strings;
    private final float master;
    private final Listener listener;
    private volatile boolean stopped;
    private volatile AudioTrack track;
    private volatile int rate;
    private Thread thread;

    /**
     * @param score   pedalled automatically if it has no pedalling of its own
     * @param strings whether the free strings sing along under the pedal
     * @param master  overall loudness before the limiter; 0.7 suits most music
     */
    public ClassicPlayer(Instrument instrument, Score score, Room room, boolean strings,
                         float master, Listener listener) {
        this.instrument = instrument;
        this.score = Pedal.auto(score);
        this.room = room;
        this.strings = strings;
        this.master = master;
        this.listener = listener;
    }

    /** The usual setup: natural hall, singing strings, everyday loudness. */
    public ClassicPlayer(Instrument instrument, Score score, Listener listener) {
        this(instrument, score, Room.NATURAL, true, 0.7f, listener);
    }

    public synchronized void play() {
        if (thread != null) return;
        thread = new Thread(new Runnable() {
            @Override public void run() {
                boolean failed = false;
                try {
                    perform();
                } catch (RuntimeException e) {
                    failed = true;
                } finally {
                    AudioTrack t = track;
                    track = null;
                    if (t != null) {
                        try { t.stop(); } catch (IllegalStateException ignored) { }
                        t.release();
                    }
                    if (listener != null) listener.onEnd(failed);
                }
            }

            private void perform() {
                int r = AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC);
                if (r <= 0) r = 48000;
                Hall hall = room == Room.GRAND ? Hall.grand(r) : room == Room.NATURAL ? Hall.natural(r) : null;
                Resonance res = strings ? Resonance.standard(r) : null;
                Performance performance = new Performance(score, instrument, r, hall, res, master);
                // stereo only: some phones play a mono stream as silence
                int min = AudioTrack.getMinBufferSize(r, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT);
                AudioTrack t = new AudioTrack.Builder()
                        .setAudioAttributes(new AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                                .build())
                        .setAudioFormat(new AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                                .setSampleRate(r)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                                .build())
                        .setBufferSizeInBytes(Math.max(min, BLOCK * 8 * 4))
                        .setTransferMode(AudioTrack.MODE_STREAM)
                        .build();
                rate = r;
                track = t;
                if (stopped) return;
                t.play();
                float[] left = new float[BLOCK], right = new float[BLOCK], both = new float[BLOCK * 2];
                long total = 0;
                while (!stopped) {
                    int n = performance.render(left, right, BLOCK);
                    for (int i = 0; i < n; i++) {
                        both[2 * i] = left[i];
                        both[2 * i + 1] = right[i];
                    }
                    if (n > 0) t.write(both, 0, n * 2, AudioTrack.WRITE_BLOCKING);
                    total += n;
                    if (n < BLOCK) break;
                }
                // let the last frames leave the buffer before the stream closes
                for (int i = 0; i < 100 && !stopped && (t.getPlaybackHeadPosition() & 0xFFFFFFFFL) < total; i++) {
                    try { Thread.sleep(20); } catch (InterruptedException e) { break; }
                }
            }
        }, "classic");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    /** Stops at once; the listener still hears of the end. */
    public void stop() {
        stopped = true;
        AudioTrack t = track;
        if (t != null) {
            try { t.pause(); t.flush(); } catch (IllegalStateException ignored) { }
        }
    }

    /** Seconds heard so far — from the speaker, not from the renderer — for moving a cursor or a cat's paws. */
    public double position() {
        AudioTrack t = track;
        int r = rate;
        if (t == null || r <= 0) return 0;
        try {
            return (t.getPlaybackHeadPosition() & 0xFFFFFFFFL) / (double) r;
        } catch (IllegalStateException e) {
            return 0;
        }
    }
}
