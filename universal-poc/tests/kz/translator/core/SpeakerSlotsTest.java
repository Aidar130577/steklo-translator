package kz.translator.core;

public final class SpeakerSlotsTest {
    public static void main(String[] args) {
        SpeakerSlots slots = new SpeakerSlots();
        expect(0, slots.assign(new float[]{0, 0}));
        expect(0, slots.assign(new float[]{1, 0}));
        expect(1, slots.assign(new float[]{0.2f, 0.98f}));
        expect(0, slots.assign(new float[]{0.99f, 0.1f}));
        expect(1, slots.assign(new float[]{0.15f, 0.95f}));
        slots.clear();
        expect(0, slots.assign(new float[]{0.15f, 0.95f}));
        slots.clear();
        expect(0, slots.assign(new float[]{Float.MAX_VALUE, 0}));
        expect(1, slots.assign(new float[]{0, Float.MAX_VALUE}));
        expect(0, slots.assign(new float[]{Float.MAX_VALUE, 0}));
        expect(1, slots.assign(new float[]{0, Float.MAX_VALUE}));
        System.out.println("PASS: 10 speaker slot checks");
    }

    private static void expect(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
