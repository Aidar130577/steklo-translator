package kz.translator.core;

import java.util.Arrays;
import java.util.function.Consumer;

/** Converts 48 kHz stereo PCM to bounded 16 kHz mono speech candidates. */
public final class PlaybackSegments {
    private static final int FRAME = 320;
    private static final int START_FRAMES = 4;
    private static final int END_FRAMES = 24;
    private static final int MAX_FRAMES = 280;
    private final float[] frame = new float[FRAME];
    private final float[] prefix = new float[FRAME * START_FRAMES];
    private final float[] segment = new float[FRAME * MAX_FRAMES];
    private int sum, sourceCount, frameCount, prefixCount, voiceFrames, silentFrames, length;

    public void accept(short[] pcm, int count, Consumer<float[]> output) {
        if (pcm == null || output == null || count < 0 || count > pcm.length) {
            throw new IllegalArgumentException("Invalid PCM buffer or consumer");
        }
        for (int i = 0; i < count; i++) {
            sum += pcm[i];
            if (++sourceCount != 6) continue;
            frame[frameCount++] = sum / (6f * 32768f);
            sourceCount = sum = 0;
            if (frameCount == FRAME) {
                frameCount = 0;
                finishFrame(output);
            }
        }
    }

    private void finishFrame(Consumer<float[]> output) {
        double energy = 0;
        for (float sample : frame) energy += sample * sample;
        boolean voice = energy / FRAME >= 0.0001;
        if (length == 0) {
            if (!voice) {
                prefixCount = 0;
                return;
            }
            System.arraycopy(frame, 0, prefix, prefixCount++ * FRAME, FRAME);
            if (prefixCount < START_FRAMES) return;
            length = prefix.length;
            voiceFrames = START_FRAMES;
            System.arraycopy(prefix, 0, segment, 0, length);
            return;
        }
        System.arraycopy(frame, 0, segment, length, FRAME);
        length += FRAME;
        if (voice) {
            voiceFrames++;
            silentFrames = 0;
        } else {
            silentFrames++;
        }
        if (silentFrames < END_FRAMES && length < segment.length) return;
        float[] completed = voiceFrames >= 10
                ? Arrays.copyOf(segment, length - Math.max(0, silentFrames - 4) * FRAME)
                : null;
        length = prefixCount = voiceFrames = silentFrames = 0;
        if (completed != null) output.accept(completed);
    }

    public void clear() {
        Arrays.fill(frame, 0f);
        Arrays.fill(prefix, 0f);
        Arrays.fill(segment, 0f);
        length = prefixCount = voiceFrames = silentFrames = sourceCount = sum = frameCount = 0;
    }
}
