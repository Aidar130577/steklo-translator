package kz.translator.core;

import java.util.ArrayList;
import java.util.Arrays;

public final class PlaybackSegmentsTest {
    public static void main(String[] args) {
        PlaybackSegments segmenter = new PlaybackSegments();
        var found = new ArrayList<float[]>();
        short[] silence = new short[1920];
        short[] voice = new short[1920];
        Arrays.fill(voice, (short) 3000);
        for (int i = 0; i < 40; i++) segmenter.accept(silence, silence.length, found::add);
        if (!found.isEmpty()) throw new AssertionError("silence is not speech");
        for (int i = 0; i < 15; i++) {
            segmenter.accept(voice, voice.length - 1, found::add);
            segmenter.accept(voice, 1, found::add);
        }
        for (int i = 0; i < 24; i++) segmenter.accept(silence, silence.length, found::add);
        if (found.size() != 1 || found.get(0).length != 19 * 320) throw new AssertionError("speech boundary");
        if (Math.abs(found.get(0)[0] - 3000 / 32768f) > .0001f) throw new AssertionError("PCM conversion");
        segmenter.clear();
        found.clear();
        for (int i = 0; i < 281; i++) segmenter.accept(voice, voice.length, found::add);
        if (found.size() != 1 || found.get(0).length != 280 * 320) throw new AssertionError("bounded segment");
        segmenter.clear();
        for (int i = 0; i < 279; i++) segmenter.accept(voice, voice.length, found::add);
        try {
            segmenter.accept(voice, voice.length, samples -> { throw new IllegalStateException("consumer failure"); });
            throw new AssertionError("expected consumer failure");
        } catch (IllegalStateException expected) {
            if (!"consumer failure".equals(expected.getMessage())) throw expected;
        }
        found.clear();
        for (int i = 0; i < 15; i++) segmenter.accept(voice, voice.length, found::add);
        for (int i = 0; i < 24; i++) segmenter.accept(silence, silence.length, found::add);
        if (found.size() != 1 || found.get(0).length != 19 * 320) throw new AssertionError("recovery after consumer failure");
        segmenter.clear();
        found.clear();
        for (int i = 0; i < 15; i++) segmenter.accept(voice, voice.length, found::add);
        expectInvalid(() -> segmenter.accept(voice, voice.length + 1, found::add));
        expectInvalid(() -> segmenter.accept(voice, -1, found::add));
        expectInvalid(() -> segmenter.accept(null, 0, found::add));
        expectInvalid(() -> segmenter.accept(voice, voice.length, null));
        segmenter.accept(voice, 0, found::add);
        for (int i = 0; i < 24; i++) segmenter.accept(silence, silence.length, found::add);
        if (found.size() != 1 || found.get(0).length != 19 * 320) throw new AssertionError("invalid input changed state");
        System.out.println("PASS: 10 playback segment checks");
    }
    private static void expectInvalid(Runnable action) {
        try {
            action.run();
            throw new AssertionError("expected invalid input rejection");
        } catch (IllegalArgumentException expected) {
            // Expected before any PCM state is changed.
        }
    }
}
