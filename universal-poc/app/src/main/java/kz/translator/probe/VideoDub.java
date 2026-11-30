package kz.translator.probe;

import android.content.Context;
import android.media.AudioAttributes;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;

import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.stream.Collectors;

final class VideoDub implements AutoCloseable {
    private static final long STALE_MS = 6000;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final LocalSpeech speech;
    private final LocalTranslation translation;
    private final Consumer<String> status;
    private final AtomicBoolean busy = new AtomicBoolean();
    private final int preset;
    private TextToSpeech tts;
    private Voice voice;
    private long sequence;
    private String playing;
    private boolean closed;
    private final Runnable stopSpeech = () -> {
        if (playing != null) {
            playing = null;
            tts.stop();
            busy.set(false);
        }
    };

    VideoDub(Context context, int preset, Consumer<String> status) {
        this.preset = preset;
        this.status = status;
        speech = new LocalSpeech(context);
        translation = new LocalTranslation(context);
        if (translation.installed()) {
            tts = new TextToSpeech(context, result -> main.post(() -> {
                if (!closed && result == TextToSpeech.SUCCESS) configureVoice();
            }));
        }
    }

    boolean installed() {
        return translation.installed();
    }

    private void configureVoice() {
        var supplied = tts.getVoices();
        List<Voice> voices = (supplied == null ? Collections.<Voice>emptySet() : supplied).stream()
                .filter(v -> "ru".equals(v.getLocale().getLanguage()) && !v.isNetworkConnectionRequired()
                        && (v.getFeatures() == null || !v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)))
                .sorted(Comparator.comparingInt(Voice::getQuality).reversed().thenComparing(Voice::getName))
                .collect(Collectors.toList());
        if (voices.isEmpty()) return;
        Voice selected = voices.get(preset == 0 ? 0 : Math.min(1, voices.size() - 1));
        if (tts.setVoice(selected) != TextToSpeech.SUCCESS) return;
        voice = selected;
        tts.setPitch(preset == 0 ? 1f : 0.84f);
        tts.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onDone(String id) { main.post(() -> finished(id)); }
            @Override public void onError(String id) { main.post(() -> finished(id)); }
        });
    }

    // The capture thread never queues more than one segment from all processing stages combined.
    void offer(float[] samples) {
        if (!busy.compareAndSet(false, true)) {
            Arrays.fill(samples, 0f);
            return;
        }
        long captured = SystemClock.elapsedRealtime();
        main.post(() -> {
            if (closed) {
                Arrays.fill(samples, 0f);
                return;
            }
            speech.recognizePlayback(samples, utterance -> {
                if (closed) return;
                if (utterance == null || utterance.language() == null || expired(captured)) {
                    busy.set(false);
                    return;
                }
                if ("ru".equals(utterance.language())) {
                    busy.set(false);
                    return;
                }
                translation.translate(utterance.language(), "ru", utterance.text(),
                        result -> deliver(result, captured));
            });
        });
    }

    private static boolean expired(long captured) {
        return SystemClock.elapsedRealtime() - captured > STALE_MS;
    }

    private void deliver(String text, long captured) {
        if (closed) return;
        if (text == null || text.trim().isEmpty() || expired(captured)) {
            busy.set(false);
            return;
        }
        status.accept(text);
        if (voice == null) {
            busy.set(false);
            return;
        }
        playing = Long.toString(++sequence);
        if (tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, playing) == TextToSpeech.ERROR) {
            finished(playing);
        } else {
            main.postDelayed(stopSpeech, 11000);
        }
    }

    private void finished(String id) {
        if (!id.equals(playing)) return;
        playing = null;
        main.removeCallbacks(stopSpeech);
        busy.set(false);
    }

    @Override
    public void close() {
        closed = true;
        main.removeCallbacks(stopSpeech);
        if (tts != null) {
            tts.stop();
            tts.shutdown();
        }
        speech.close();
        translation.close();
    }
}
