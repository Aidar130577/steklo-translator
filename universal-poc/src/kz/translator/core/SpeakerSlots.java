package kz.translator.core;

import java.util.Arrays;

/** Two anonymous voices scoped to one playback session. */
public final class SpeakerSlots {
    private static final double MATCH = 0.55;
    private final float[][] slots = new float[2][];

    public int assign(float[] embedding) {
        if (embedding == null || embedding.length == 0) return 0;
        float[] candidate = normalized(embedding);
        if (candidate == null) return 0;
        if (slots[0] == null) {
            slots[0] = candidate;
            return 0;
        }
        if (slots[0].length != candidate.length) return 0;
        double first = dot(slots[0], candidate);
        if (slots[1] == null && first < MATCH) {
            slots[1] = candidate;
            return 1;
        }
        double second = slots[1] == null ? -1 : dot(slots[1], candidate);
        int choice = second > first ? 1 : 0;
        if (Math.max(first, second) >= MATCH) {
            float[] current = slots[choice];
            for (int i = 0; i < current.length; i++) candidate[i] = .8f * current[i] + .2f * candidate[i];
            float[] updated = normalized(candidate);
            if (updated != null) {
                Arrays.fill(current, 0f);
                slots[choice] = updated;
            }
        }
        Arrays.fill(candidate, 0f);
        return choice;
    }

    private static double dot(float[] left, float[] right) {
        double value = 0;
        for (int i = 0; i < left.length; i++) value += (double) left[i] * right[i];
        return value;
    }

    private static float[] normalized(float[] values) {
        double norm = Math.sqrt(dot(values, values));
        if (!Double.isFinite(norm) || norm < 1e-6) return null;
        float[] normalized = new float[values.length];
        for (int i = 0; i < values.length; i++) normalized[i] = (float) (values[i] / norm);
        return normalized;
    }

    public void clear() {
        for (float[] slot : slots) if (slot != null) Arrays.fill(slot, 0f);
        Arrays.fill(slots, null);
    }
}
