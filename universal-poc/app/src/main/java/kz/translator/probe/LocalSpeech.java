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
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig;

import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import kz.translator.core.DialogueLanguages;

final class LocalSpeech implements AutoCloseable {
    private static final int RATE = 16000;
    private static final int FRAME = RATE / 50;
    private static final int PRE_ROLL = 12 * FRAME;
    private static final int MAX_SAMPLES = RATE * 15;
    private static final int END_SILENCE = RATE;
    private static final int MIN_VOICE = RATE / 5;

    record Utterance(String text, String language) {}

    private final Context context;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private OfflineRecognizer recognizer;
    private Capture current;

    LocalSpeech(Context context) {
        this.context = context.getApplicationContext();
    }

    void listen(Consumer<Utterance> result, Runnable failure) {
        stop();
        Capture capture = new Capture();
        current = capture;
        worker.execute(() -> {
            try {
                if (capture.cancelled) return;
                if (recognizer == null) recognizer = openRecognizer();
                if (capture.cancelled) return;
                float[] audio = capture.readPhrase();
                Utterance output = null;
                if (audio != null) {
                    try {
                        if (capture.cancelled) return;
                        output = transcribe(audio);
                    } finally {
                        Arrays.fill(audio, 0f);
                    }
                }
                Utterance utterance = output;
                main.post(() -> {
                    if (current == capture) result.accept(utterance);
                });
            } catch (RuntimeException | LinkageError e) {
                main.post(() -> {
                    if (current == capture) failure.run();
                });
            }
        });
    }

    private OfflineRecognizer openRecognizer() {
        OfflineWhisperModelConfig whisper = new OfflineWhisperModelConfig();
        whisper.setEncoder("tiny-encoder.int8.onnx");
        whisper.setDecoder("tiny-decoder.int8.onnx");
        whisper.setLanguage("");
        OfflineModelConfig model = new OfflineModelConfig();
        model.setWhisper(whisper);
        model.setTokens("tiny-tokens.txt");
        model.setNumThreads(2);
        OfflineRecognizerConfig config = new OfflineRecognizerConfig();
        config.setModelConfig(model);
        return new OfflineRecognizer(context.getAssets(), config);
    }

    private Utterance transcribe(float[] audio) {
        OfflineStream stream = recognizer.createStream();
        try {
            stream.acceptWaveform(audio, RATE);
            recognizer.decode(stream);
            var result = recognizer.getResult(stream);
            String tag = result.getLang().replace("<|", "").replace("|>", "");
            String text = result.getText().trim();
            return text.isEmpty() ? null : new Utterance(text, DialogueLanguages.fromTag(tag));
        } finally {
            stream.release();
        }
    }

    void stop() {
        Capture capturing = current;
        current = null;
        if (capturing != null) capturing.cancel();
    }

    @Override
    public void close() {
        stop();
        worker.execute(() -> {
            if (recognizer != null) recognizer.release();
        });
        worker.shutdown();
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
            if (microphone != null && microphone.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) {
                microphone.stop();
            }
        }

        private synchronized void release() {
            if (microphone == null) return;
            try {
                if (microphone.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) microphone.stop();
            } finally {
                microphone.release();
                microphone = null;
            }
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
                AudioRecord input = startRecording();
                if (input == null) return null;
                long deadline = SystemClock.elapsedRealtime() + 12000;
                while (!cancelled && used < MAX_SAMPLES && SystemClock.elapsedRealtime() < deadline) {
                    int count = input.read(frame, 0, frame.length, AudioRecord.READ_NON_BLOCKING);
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
                        deadline = SystemClock.elapsedRealtime() + 15000;
                    }
                    for (int i = 0; i < count && used < MAX_SAMPLES; i++) phrase[used++] = frame[i] / 32768f;
                    if (speaking) {
                        voiced += count;
                        trailing = 0;
                    } else {
                        trailing += count;
                        if (trailing >= END_SILENCE) break;
                    }
                }
                if (cancelled || voiced < MIN_VOICE) return null;
                return Arrays.copyOf(phrase, used - Math.max(0, trailing - RATE / 5));
            } finally {
                Arrays.fill(frame, (short) 0);
                Arrays.fill(phrase, 0f);
                Arrays.fill(preRoll, 0f);
                release();
            }
        }
    }
}
