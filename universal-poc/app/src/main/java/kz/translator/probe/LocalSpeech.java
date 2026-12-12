package kz.translator.probe;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.k2fsa.sherpa.onnx.OfflineModelConfig;
import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;

import java.io.IOException;
import java.util.Arrays;
import org.json.JSONException;
import org.json.JSONObject;
import org.vosk.Model;
import org.vosk.Recognizer;
import org.vosk.android.StorageService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import kz.translator.core.DialogueLanguages;
import kz.translator.core.SpeakerSlots;

final class LocalSpeech implements AutoCloseable {
    private static final String KAZAKH_MODEL = "vosk-model-small-kz-0.42";
    private static final String RUSSIAN_MODEL = "vosk-model-small-ru-0.22";
    private static final String TARGET_GRAMMAR = """
            ["переводи на китайский", "переводи на английский", "переводи на казахский",
             "на китайский", "на английский", "на казахский",
             "китайский", "английский", "казахский", "[unk]"]
            """;
    private static final int RATE = 16000;
    private static final int FRAME = RATE / 50;
    private static final int PRE_ROLL = 12 * FRAME;
    private static final int MAX_PHRASE_MS = 25000;
    private static final int MAX_SAMPLES = RATE * MAX_PHRASE_MS / 1000;
    private static final int END_SILENCE = RATE;
    private static final int MIN_VOICE = RATE / 5;

    record Utterance(String text, String language) {}
    record VideoUtterance(Utterance utterance, int speaker) {}

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ThreadPoolExecutor worker = new ThreadPoolExecutor(1, 1, 0L,
            TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
    private Runnable pendingCapture;
    private OfflineRecognizer recognizer;
    private Model kazakh;
    private Model commands;
    private SpeakerEmbeddingExtractor speakerEmbedding;
    private final SpeakerSlots speakers = new SpeakerSlots();
    private volatile Capture current;
    private volatile boolean closed;

    LocalSpeech(Context context) {
        this.context = context.getApplicationContext();
    }

    void listen(String hint, Consumer<Utterance> result, Runnable failure) {
        listen(hint, false, result, failure);
    }

    void listenForTarget(Consumer<Utterance> result, Runnable failure) {
        listen("ru", true, result, failure);
    }

    private synchronized void listen(String hint, boolean command, Consumer<Utterance> result, Runnable failure) {
        if (closed) {
            main.post(failure);
            return;
        }
        stop();
        Capture capture = new Capture();
        current = capture;
        Runnable task = () -> {
            try {
                if (capture.cancelled) return;
                float[] audio = capture.readPhrase();
                Utterance output = null;
                if (audio != null) {
                    try {
                        // Keep cleanup inside the audio wiping scope even if release fails.
                        capture.release();
                        if (capture.cancelled) return;
                        output = command ? transcribeCommand(audio) : transcribe(audio, hint);
                    } finally {
                        Arrays.fill(audio, 0f);
                    }
                }
                Utterance utterance = output;
                main.post(() -> {
                    if (current == capture) result.accept(utterance);
                });
            } catch (IOException | JSONException | RuntimeException | LinkageError e) {
                main.post(() -> {
                    if (current == capture) failure.run();
                });
            } finally {
                releaseSafely("Microphone", capture::release);
            }
        };
        pendingCapture = task;
        worker.execute(task);
    }

    // Bound retained playback audio even if the producer outruns local ASR.
    private final java.util.concurrent.Semaphore playbackSlots = new java.util.concurrent.Semaphore(2);

    // Serialize submission with close(): no playback task may enter after model cleanup is queued.
    synchronized void recognizePlayback(float[] samples, boolean identifySpeaker, Consumer<VideoUtterance> callback) {
        if (closed || samples.length == 0 || samples.length > MAX_SAMPLES || !playbackSlots.tryAcquire()) {
            Arrays.fill(samples, 0f);
            main.post(() -> callback.accept(null));
            return;
        }
        try {
            worker.execute(() -> {
                VideoUtterance result = null;
                try {
                    if (!closed) {
                        Utterance utterance = transcribe(samples, null);
                        if (!closed && utterance != null) {
                            int speaker = identifySpeaker && samples.length >= RATE ? speakerOf(samples) : 0;
                            result = new VideoUtterance(utterance, speaker);
                        }
                    }
                } catch (IOException | JSONException | RuntimeException | LinkageError ignored) {
                    // No partial or failed recognition leaves the playback session.
                } finally {
                    Arrays.fill(samples, 0f);
                    playbackSlots.release();
                }
                VideoUtterance output = result;
                main.post(() -> callback.accept(closed ? null : output));
            });
        } catch (java.util.concurrent.RejectedExecutionException e) {
            playbackSlots.release();
            Arrays.fill(samples, 0f);
            main.post(() -> callback.accept(null));
        }
    }

    private int speakerOf(float[] samples) {
        try {
            if (speakerEmbedding == null) {
                speakerEmbedding = new SpeakerEmbeddingExtractor(context.getAssets(),
                        new SpeakerEmbeddingExtractorConfig("campplus.onnx", 2, false, "cpu"));
            }
            var stream = speakerEmbedding.createStream();
            try {
                stream.acceptWaveform(samples, RATE);
                stream.inputFinished();
                if (!speakerEmbedding.isReady(stream)) return 0;
                float[] embedding = speakerEmbedding.compute(stream);
                if (embedding == null) return 0;
                try {
                    return speakers.assign(embedding);
                } finally {
                    Arrays.fill(embedding, 0f);
                }
            } finally {
                stream.release();
            }
        } catch (RuntimeException | LinkageError e) {
            return 0;
        }
    }

    private OfflineRecognizer openRecognizer() {
        OfflineWhisperModelConfig whisper = new OfflineWhisperModelConfig();
        whisper.setEncoder("base-encoder.int8.onnx");
        whisper.setDecoder("base-decoder.int8.onnx");
        whisper.setLanguage("");
        OfflineModelConfig model = new OfflineModelConfig();
        model.setWhisper(whisper);
        model.setTokens("base-tokens.txt");
        model.setNumThreads(2);
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setModelConfig(model);
        return new OfflineRecognizer(context.getAssets(), config);
    }

    private Utterance transcribe(float[] audio, String hint) throws IOException, JSONException {
        if ("kk".equals(hint)) return transcribeKazakh(audio);
        if (recognizer == null) recognizer = openRecognizer();
        OfflineStream stream = recognizer.createStream();
        try {
            if (hint != null) stream.setOption("language", hint);
            stream.setOption("max_tokens_per_second", "12");
            stream.acceptWaveform(audio, RATE);
            recognizer.decode(stream);
            var result = recognizer.getResult(stream);
            String rawTag = result.getLang();
            String tag = rawTag == null ? "" : rawTag.replace("<|", "").replace("|>", "");
            String language = DialogueLanguages.fromTag(tag);
            // A manually selected language is an explicit fallback, never guess in auto mode.
            if (language == null && hint != null) language = DialogueLanguages.fromTag(hint);
            if ("kk".equals(language)) return transcribeKazakh(audio);
            String rawText = result.getText();
            String text = rawText == null ? "" : rawText.trim();
            return text.isEmpty() ? null : new Utterance(text, language);
        } finally {
            stream.release();
        }
    }

    private Utterance transcribeKazakh(float[] audio) throws IOException, JSONException {
        if (kazakh == null) kazakh = openVosk(KAZAKH_MODEL);
        return transcribeVosk(audio, kazakh, "kk", null);
    }

    private Utterance transcribeCommand(float[] audio) throws IOException, JSONException {
        if (commands == null) commands = openVosk(RUSSIAN_MODEL);
        return transcribeVosk(audio, commands, "ru", TARGET_GRAMMAR);
    }

    private Model openVosk(String name) throws IOException {
        synchronized (LocalSpeech.class) {
            return new Model(StorageService.sync(context, name, "speech-models/" + name));
        }
    }

    private Utterance transcribeVosk(float[] audio, Model model, String language, String grammar)
            throws IOException, JSONException {
        short[] pcm = new short[audio.length];
        for (int i = 0; i < audio.length; i++) {
            // Saturate rather than wrapping +1.0 to negative full scale.
            pcm[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(audio[i] * 32768f)));
        }
        try (Recognizer decoder = grammar == null ? new Recognizer(model, RATE)
                : new Recognizer(model, RATE, grammar)) {
            decoder.acceptWaveForm(pcm, pcm.length);
            String text = new JSONObject(decoder.getFinalResult()).optString("text").trim();
            return text.isEmpty() ? null : new Utterance(text, language);
        } finally {
            Arrays.fill(pcm, (short) 0);
        }
    }

    synchronized void stop() {
        Capture capturing = current;
        current = null;
        if (pendingCapture != null) {
            worker.remove(pendingCapture);
            pendingCapture = null;
        }
        if (capturing != null) {
            try {
                capturing.cancel();
            } catch (RuntimeException | LinkageError e) {
                // AudioRecord may already be invalidated by the OS.
                // The capture is cancelled and detached even if release fails.
                android.util.Log.w("LocalSpeech", "Microphone cleanup failed", e);
            }
        }
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        stop();
        worker.execute(() -> {
            try {
                if (recognizer != null) releaseSafely("Whisper", recognizer::release);
                if (kazakh != null) releaseSafely("Kazakh", kazakh::close);
                if (commands != null) releaseSafely("Commands", commands::close);
                if (speakerEmbedding != null) releaseSafely("Speaker", speakerEmbedding::release);
            } finally {
                recognizer = null;
                kazakh = null;
                commands = null;
                speakerEmbedding = null;
                speakers.clear();
            }
        });
        worker.shutdown();
    }

    private static void releaseSafely(String name, Runnable release) {
        try {
            release.run();
        } catch (RuntimeException | LinkageError e) {
            android.util.Log.w("LocalSpeech", name + " cleanup failed", e);
        }
    }

    private final class Capture {
        private AudioRecord microphone;
        private volatile boolean cancelled;

        private synchronized AudioRecord startRecording() {
            if (cancelled) return null;
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    != PackageManager.PERMISSION_GRANTED) {
                throw new SecurityException("Microphone permission is required");
            }
            int minimum = AudioRecord.getMinBufferSize(RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (minimum <= 0) throw new IllegalStateException("Microphone format unavailable");
            try {
                microphone = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                        Math.max(minimum, FRAME * 8));
                if (microphone.getState() != AudioRecord.STATE_INITIALIZED) {
                    throw new IllegalStateException("Microphone unavailable");
                }
                microphone.startRecording();
                if (microphone.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IllegalStateException("Recording did not start");
                }
                return microphone;
            } catch (SecurityException e) {
                throw new SecurityException("Microphone permission unavailable", e);
            }
        }

        private synchronized void cancel() {
            cancelled = true;
            release();
        }

        private synchronized void release() {
            if (microphone == null) return;
            AudioRecord record = microphone;
            microphone = null;
            try {
                if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) record.stop();
            } finally {
                record.release();
            }
        }

        private synchronized int read(short[] frame) {
            return microphone == null ? 0 : microphone.read(frame, 0, frame.length, AudioRecord.READ_NON_BLOCKING);
        }

        private float[] readPhrase() {
            short[] frame = new short[FRAME];
            float[] phrase = new float[MAX_SAMPLES];
            float[] preRoll = new float[PRE_ROLL];
            int used = 0;
            int rolled = 0;
            int voiced = 0;
            int trailing = 0;
            double noise = 0.003;
            boolean started = false;

            try {
                if (startRecording() == null) return null;
                long deadline = SystemClock.elapsedRealtime() + 12000;
                while (!cancelled && used < MAX_SAMPLES && SystemClock.elapsedRealtime() < deadline) {
                    int count = read(frame);
                    if (count < 0) {
                        if (cancelled) return null;
                        throw new IllegalStateException("Microphone read failed");
                    }
                    if (count == 0) {
                        SystemClock.sleep(12);
                        continue;
                    }
                    double squares = 0;
                    for (int i = 0; i < count; i++) {
                        double sample = frame[i] / 32768.0;
                        squares += sample * sample;
                    }
                    double rms = Math.sqrt(squares / count);
                    boolean speaking = rms > Math.max(0.010, noise * 2.8);
                    if (!started && !speaking) {
                        noise = 0.97 * noise + 0.03 * rms;
                        for (int i = 0; i < count; i++) preRoll[rolled++ % PRE_ROLL] = frame[i] / 32768f;
                        continue;
                    }
                    if (!started) {
                        int first = Math.max(0, rolled - PRE_ROLL);
                        for (int i = first; i < rolled; i++) phrase[used++] = preRoll[i % PRE_ROLL];
                        started = true;
                        deadline = SystemClock.elapsedRealtime() + MAX_PHRASE_MS;
                    }
                    int accepted = Math.min(count, MAX_SAMPLES - used);
                    for (int i = 0; i < accepted; i++) phrase[used++] = frame[i] / 32768f;
                    if (speaking) {
                        voiced += accepted;
                        trailing = 0;
                    } else {
                        trailing += accepted;
                        if (trailing >= END_SILENCE) break;
                    }
                }
                // A hard phrase limit must not discard continuous speech.
                if (cancelled || voiced < MIN_VOICE) return null;
                // Release before allocating the returned audio: a cleanup exception must not
                // strand an unwiped copy that the caller never receives.
                release();
                if (cancelled) return null;
                return Arrays.copyOf(phrase, used - Math.max(0, trailing - RATE / 5));
            } finally {
                Arrays.fill(frame, (short) 0);
                Arrays.fill(phrase, 0f);
                Arrays.fill(preRoll, 0f);
                // A failed final cleanup must not discard an already allocated audio copy.
                releaseSafely("Microphone", this::release);
            }
        }
    }
}
