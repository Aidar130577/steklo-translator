package kz.translator.probe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

import kz.translator.core.DialogueLanguages;
import kz.translator.core.DialoguePipeline;
import kz.translator.core.DialogueSession;

public final class DialogueActivity extends Activity implements DialoguePipeline.Ports {
    private static final int MICROPHONE = 1;
    private static final int MODEL = 2;
    private static final long ECHO_TAIL_MS = 400;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final DialoguePipeline pipeline = new DialoguePipeline(this);

    private LocalTranslation translation;
    private TextToSpeech tts;
    private SpeechRecognizer recognizer;
    private Runnable recognitionTimeout;
    private Runnable speechTimeout;
    private Runnable speechDone;
    private String utterance;
    private long speechId;
    private boolean voiceReady;
    private boolean importing;
    private boolean visible;
    private boolean destroyed;
    private String detectedLanguage;
    private String target;
    private TextView status;
    private TextView transcript;
    private Button start;
    private Button model;

    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        translation = new LocalTranslation(this, new File(getFilesDir(), "gemma3-1b-it.task"));

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        panel.setPadding(pad, pad, pad, pad);
        status = new TextView(this);
        status.setTextSize(22);
        panel.addView(status);
        start = addButton(panel, "Начать разговор", this::requestStart);
        addButton(panel, "Остановить", () -> {
            pipeline.stop();
            transcript.setText("");
            status.setText("Разговор остановлен.");
        });
        model = addButton(panel, "Установить модель перевода", this::pickModel);
        transcript = new TextView(this);
        transcript.setTextSize(19);
        panel.addView(transcript);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        setContentView(scroll);
        refreshModelControls();
        tts = new TextToSpeech(this, result -> main.post(() -> {
            if (destroyed) return;
            voiceReady = result == TextToSpeech.SUCCESS;
            if (voiceReady) setSpeechListener();
        }));
    }

    private Button addButton(LinearLayout panel, String label, Runnable action) {
        Button button = new Button(this);
        button.setText(label);
        button.setMinHeight(Math.round(52 * getResources().getDisplayMetrics().density));
        button.setOnClickListener(v -> action.run());
        panel.addView(button, LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        return button;
    }

    private void refreshModelControls() {
        boolean installed = translation.installed();
        model.setVisibility(installed ? View.GONE : View.VISIBLE);
        model.setEnabled(!importing);
        start.setEnabled(installed && !importing);
        status.setText(installed ? "Начните разговор и назовите язык по-русски."
                : "Выберите файл Gemma 3 1B IT (.task) для локального перевода.");
    }

    private void pickModel() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/octet-stream");
        try {
            startActivityForResult(intent, MODEL);
        } catch (android.content.ActivityNotFoundException e) {
            status.setText("На устройстве нет приложения для выбора файла.");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != MODEL || result != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        importing = true;
        refreshModelControls();
        status.setText("Установка локальной модели…");
        translation.install(uri, ok -> {
            if (destroyed) return;
            importing = false;
            refreshModelControls();
            if (!ok) status.setText("Не удалось установить модель. Проверьте файл и свободное место.");
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        if (!importing) refreshModelControls();
    }

    @Override
    protected void onStop() {
        visible = false;
        pipeline.stop();
        transcript.setText("");
        if (!importing) refreshModelControls();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        pipeline.stop();
        if (tts != null) tts.shutdown();
        translation.close();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void requestStart() {
        if (Build.VERSION.SDK_INT < 34) {
            status.setText("Для автоматического определения языка речи требуется Android 14 или новее.");
            return;
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
            status.setText("Локальное распознавание речи недоступно. Установите системные офлайн-пакеты.");
            return;
        }
        if (localVoice("ru") == null) {
            status.setText("Установите русский офлайн-голос в настройках синтеза речи.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MICROPHONE);
            return;
        }
        selectTarget();
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != MICROPHONE) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) requestStart();
        else status.setText("Чтобы начать разговор, разрешите доступ к микрофону.");
    }

    private void selectTarget() {
        if (!visible || Build.VERSION.SDK_INT < 34) return;
        pipeline.stop();
        transcript.setText("");
        status.setText("Скажите: «Переводи на китайский», «на английский» или «на казахский».");
        play("На какой язык переводить?", "ru", () -> recognize(false, choice -> {
            stopListening();
            String selected = choice == null ? null : DialogueLanguages.targetCommand(choice, true);
            if (selected == null) {
                status.setText("Язык не распознан. Нажмите «Начать разговор» и повторите.");
            } else if (localVoice(selected) == null) {
                status.setText("Установите офлайн-голос для выбранного языка в настройках синтеза речи.");
            } else {
                begin(selected);
            }
        }, () -> {
            stopListening();
            error("LISTEN_FAILURE");
        }));
    }

    private void begin(String selected) {
        target = selected;
        status.setText(DialogueLanguages.name(selected));
        play(DialogueLanguages.name(selected), "ru", () -> pipeline.start(selected));
    }

    @android.annotation.TargetApi(34)
    private void recognize(boolean auto, Consumer<String> result, Runnable failure) {
        stopListening();
        if (!visible) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            main.post(failure);
            return;
        }
        Intent request = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        request.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        request.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true);
        request.putExtra(RecognizerIntent.EXTRA_LANGUAGE, auto ? DialogueLanguages.locale(target) : "ru-RU");
        request.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1);
        ArrayList<String> languages = new ArrayList<>(List.of("ru-RU", "zh-CN", "en-US", "kk-KZ"));
        if (auto) {
            request.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true);
            request.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, languages);
            request.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_SWITCH,
                    RecognizerIntent.LANGUAGE_SWITCH_BALANCED);
            request.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_SWITCH_ALLOWED_LANGUAGES, languages);
        }
        detectedLanguage = null;
        try {
            SpeechRecognizer current = SpeechRecognizer.createOnDeviceSpeechRecognizer(this);
            recognizer = current;
            current.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rms) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onPartialResults(Bundle params) {}
                @Override public void onEvent(int type, Bundle params) {}

                @Override public void onLanguageDetection(Bundle data) {
                    if (recognizer != current || !auto) return;
                    int confidence = data.getInt(SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL);
                    if (confidence < SpeechRecognizer.LANGUAGE_DETECTION_CONFIDENCE_LEVEL_CONFIDENT) return;
                    String language = DialogueLanguages.fromTag(data.getString(SpeechRecognizer.DETECTED_LANGUAGE));
                    int switched = data.getInt(SpeechRecognizer.LANGUAGE_SWITCH_RESULT);
                    if (switched == SpeechRecognizer.LANGUAGE_SWITCH_RESULT_SUCCEEDED
                            || (target.equals(language) && switched == SpeechRecognizer.LANGUAGE_SWITCH_RESULT_NOT_ATTEMPTED)) {
                        detectedLanguage = language;
                    } else {
                        detectedLanguage = null;
                    }
                }

                @Override public void onError(int code) {
                    if (recognizer != current) return;
                    if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        result.accept(null);
                    } else {
                        failure.run();
                    }
                }

                @Override public void onResults(Bundle data) {
                    if (recognizer != current) return;
                    ArrayList<String> matches = data.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    result.accept(matches == null || matches.isEmpty() ? null : matches.get(0));
                }
            });
            recognitionTimeout = () -> {
                if (recognizer == current) failure.run();
            };
            main.postDelayed(recognitionTimeout, 45000);
            current.startListening(request);
        } catch (RuntimeException e) {
            stopListening();
            main.post(failure);
        }
    }

    @Override
    public void listen(long token, String sourceHint) {
        if (Build.VERSION.SDK_INT < 34) throw new IllegalStateException();
        boolean peer = "auto".equals(sourceHint);
        status.setText(peer ? "Слушаю собеседника…" : "Говорите по-русски…");
        recognize(peer, text -> {
            if (!peer && text != null) {
                if (DialogueLanguages.stopCommand(text)) {
                    pipeline.stop();
                    transcript.setText("");
                    status.setText("Разговор остановлен.");
                    return;
                }
                String selected = DialogueLanguages.targetCommand(text, false);
                if (selected != null) {
                    pipeline.stop();
                    if (localVoice(selected) == null) {
                        status.setText("Офлайн-голос для выбранного языка недоступен.");
                    } else {
                        begin(selected);
                    }
                    return;
                }
            }
            if (peer && text != null && detectedLanguage == null) {
                pipeline.listenFailed(token);
                status.setText("Язык ответа не определён. Начните разговор заново и говорите полными фразами.");
                return;
            }
            if (text == null) {
                pipeline.listenFailed(token);
                status.setText("Речь не распознана. Нажмите «Начать разговор», чтобы повторить.");
                return;
            }
            pipeline.finalSpeech(token, text);
        }, () -> pipeline.listenFailed(token));
    }

    @Override
    public void stopListening() {
        if (recognitionTimeout != null) main.removeCallbacks(recognitionTimeout);
        recognitionTimeout = null;
        SpeechRecognizer current = recognizer;
        recognizer = null;
        if (current != null) {
            try {
                current.cancel();
            } finally {
                current.destroy();
            }
        }
    }

    @Override
    public void translate(DialogueSession.Ticket ticket, String text) {
        String source = "auto".equals(ticket.sourceHint()) ? detectedLanguage : ticket.sourceHint();
        status.setText("Перевожу…");
        transcript.setText(text);
        translation.translate(source, ticket.target(), text, output -> {
            if (output == null) pipeline.failed(ticket, "TRANSLATION_FAILURE");
            else pipeline.translated(ticket, output);
        });
    }

    @Override
    public void speak(DialogueSession.Ticket ticket, String translatedText) {
        status.setText("Озвучиваю перевод…");
        transcript.setText(translatedText);
        play(translatedText, ticket.target(), () -> pipeline.spoken(ticket));
    }

    private Voice localVoice(String language) {
        if (!voiceReady) return null;
        var voices = tts.getVoices();
        if (voices == null) return null;
        return voices.stream()
                .filter(v -> !v.isNetworkConnectionRequired() && language.equals(v.getLocale().getLanguage()))
                .filter(v -> !v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))
                .min(java.util.Comparator.<Voice>comparingInt(Voice::getQuality).reversed()
                        .thenComparingInt(Voice::getLatency).thenComparing(Voice::getName))
                .orElse(null);
    }

    private void play(String text, String language, Runnable done) {
        stopListening();
        Voice voice = localVoice(language);
        utterance = Long.toString(++speechId);
        speechDone = done;
        if (voice == null || tts.setVoice(voice) != TextToSpeech.SUCCESS
                || tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, utterance) == TextToSpeech.ERROR) {
            speechFailure(utterance);
            return;
        }
        String id = utterance;
        speechTimeout = () -> speechFailure(id);
        main.postDelayed(speechTimeout, 60000);
    }

    private void setSpeechListener() {
        tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
            @Override public void onStart(String id) {}
            @Override public void onError(String id) { main.post(() -> speechFailure(id)); }
            @Override public void onStop(String id, boolean interrupted) { main.post(() -> speechFailure(id)); }
            @Override public void onDone(String id) {
                main.postDelayed(() -> {
                    if (!id.equals(utterance) || !visible) return;
                    Runnable done = speechDone;
                    clearSpeech();
                    done.run();
                }, ECHO_TAIL_MS);
            }
        });
    }

    private void speechFailure(String id) {
        if (!id.equals(utterance)) return;
        pipeline.stop();
        error("SPEECH_FAILURE");
    }

    private void clearSpeech() {
        utterance = null;
        speechDone = null;
        if (speechTimeout != null) main.removeCallbacks(speechTimeout);
        speechTimeout = null;
    }

    @Override
    public void cancelAll() {
        clearSpeech();
        try {
            stopListening();
        } finally {
            if (voiceReady) tts.stop();
        }
    }

    @Override
    public void error(String code) {
        status.setText(switch (code) {
            case "LISTEN_FAILURE" -> "Локальное распознавание недоступно. Проверьте установленные языки речи.";
            case "TRANSLATION_FAILURE" -> "Модель не смогла перевести фразу. Попробуйте более короткую реплику.";
            case "SPEECH_FAILURE" -> "Офлайн-озвучка недоступна. Проверьте голос в системных настройках.";
            default -> "Разговор прерван. Нажмите «Начать разговор», чтобы повторить.";
        });
    }
}
