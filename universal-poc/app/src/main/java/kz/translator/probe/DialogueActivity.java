package kz.translator.probe;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.speech.tts.Voice;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;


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
    private LocalSpeech speech;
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
    private String confirmedPeerLanguage;
    private String lastText;
    private String lastLanguage;
    private long voiceEngineId;
    private boolean reopenVoiceEngine;
    private boolean chooseManually;
    private Button resume;
    private Button confirmPeerLanguage;
    private Button switchTurn;
    private Button repeat;
    private TextView status;
    private TextView transcript;
    private Button start;
    private Button model;
    private Button manualLanguage;
    private Button download;
    private ModelDownloads downloads;
    private final Runnable pollDownloads = this::checkDownloads;

    @Override
    public void onCreate(Bundle saved) {
        super.onCreate(saved);
        speech = new LocalSpeech(this);
        translation = new LocalTranslation(this);
        downloads = new ModelDownloads(this);

        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        panel.setPadding(pad, pad, pad, pad);
        status = new TextView(this);
        status.setTextSize(22);
        panel.addView(status);
        start = addButton(panel, "Начать разговор", () -> requestStart(false));
        manualLanguage = addButton(panel, "Выбрать язык вручную", () -> requestStart(true));
        addButton(panel, "Остановить", () -> {
            pipeline.stop();
            clearDialogue();
            status.setText("Разговор остановлен.");
        });
        resume = addButton(panel, "Повторить реплику", pipeline::resumeInput);
        confirmPeerLanguage = addButton(panel, "Использовать выбранный язык", () -> {
            confirmedPeerLanguage = target;
            pipeline.resumeInput();
        });
        switchTurn = addButton(panel, "Сменить очередь", () -> {
            if (utterance == null) pipeline.chooseSpeaker(pipeline.state() == DialogueSession.State.LISTEN_PEER);
        });
        repeat = addButton(panel, "Повторить перевод", this::repeatTranslation);
        addButton(panel, "Офлайн-голоса", this::showVoiceSetup);
        addButton(panel, "Личный словарь", () -> startActivity(new Intent(this, DictionaryActivity.class)));
        updateTurnControls(false);
        model = addButton(panel, "Установить файл модели", this::pickModel);
        download = addButton(panel, "Скачать модель перевода", this::showModelDownload);
        transcript = new TextView(this);
        transcript.setTextSize(19);
        panel.addView(transcript);
        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);
        setContentView(scroll);
        refreshModelControls();
        initializeVoiceEngine();
    }

    private void initializeVoiceEngine() {
        long engineId = ++voiceEngineId;
        voiceReady = false;
        if (tts != null) tts.shutdown();
        tts = new TextToSpeech(this, result -> main.post(() -> {
            if (destroyed || engineId != voiceEngineId) return;
            voiceReady = result == TextToSpeech.SUCCESS;
            if (voiceReady) setSpeechListener();
        }));
    }

    private void showVoiceSetup() {
        new android.app.AlertDialog.Builder(this)
                .setMessage("Выберите установленный офлайн-голос в настройках Android. Если нужного языка нет, можно установить бесплатный eSpeak NG и выбрать его как движок синтеза речи.")
                .setPositiveButton("Настройки Android", (dialog, which) -> {
                    try {
                        startActivity(new Intent("com.android.settings.TTS_SETTINGS"));
                        reopenVoiceEngine = true;
                    } catch (android.content.ActivityNotFoundException e) {
                        status.setText("Откройте настройки синтеза речи через настройки Android.");
                    }
                })
                .setNeutralButton("Скачать eSpeak NG", (dialog, which) -> openLink(
                        "https://github.com/espeak-ng/espeak-ng/releases/tag/1.52.0"))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void updateTurnControls(boolean paused) {
        boolean listening = pipeline.state() == DialogueSession.State.LISTEN_OWNER
                || pipeline.state() == DialogueSession.State.LISTEN_PEER;
        resume.setVisibility(paused ? View.VISIBLE : View.GONE);
        confirmPeerLanguage.setVisibility(View.GONE);
        switchTurn.setVisibility(listening && utterance == null ? View.VISIBLE : View.GONE);
        repeat.setVisibility(listening && utterance == null && lastText != null ? View.VISIBLE : View.GONE);
    }

    private void clearDialogue() {
        lastText = null;
        lastLanguage = null;
        confirmedPeerLanguage = null;
        target = null;
        transcript.setText("");
        updateTurnControls(false);
    }

    private void repeatTranslation() {
        if (utterance != null || lastText == null || !pipeline.pauseInput()) return;
        status.setText("Повторяю перевод…");
        play(lastText, lastLanguage, pipeline::resumeInput);
        updateTurnControls(false);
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
        download.setVisibility(installed ? View.GONE : View.VISIBLE);
        download.setEnabled(!importing);
        start.setEnabled(installed && !importing);
        manualLanguage.setVisibility(installed ? View.VISIBLE : View.GONE);
        manualLanguage.setEnabled(!importing);
        if (installed) status.setText("Начните разговор и назовите язык по-русски.");
        else status.setText(translation.installedCount() == 0
                ? "Скачайте и установите два файла модели. Затем перевод работает офлайн."
                : "Один файл модели установлен. Установите оставшийся файл.");
    }

    private void showModelDownload() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Файлы модели NLLB")
                .setMessage("Для некоммерческого использования по лицензии CC BY-NC 4.0. Разрешить загрузку недостающих файлов по Wi-Fi? Полный комплект занимает 895 МБ. При распаковке потребуется дополнительное место.")
                .setNeutralButton("Лицензия", (dialog, which) -> openLink(LocalTranslation.MODEL_PAGE))
                .setPositiveButton("Загрузить", (dialog, which) -> startDownloads())
                .setNegativeButton("Отменить загрузки", (dialog, which) -> {
                    downloads.cancelAll();
                    refreshModelControls();
                }).show();
    }

    private void startDownloads() {
        try {
            for (LocalTranslation.ModelFile part : LocalTranslation.ModelFile.values()) {
                if (!translation.installed(part)) downloads.enqueue(part);
            }
            checkDownloads();
        } catch (RuntimeException e) {
            status.setText("Загрузка недоступна. Проверьте свободное место и настройки Android.");
        }
    }

    private void checkDownloads() {
        main.removeCallbacks(pollDownloads);
        if (!visible || destroyed || importing) return;
        long copied = 0;
        boolean pending = false;
        for (LocalTranslation.ModelFile part : LocalTranslation.ModelFile.values()) {
            ModelDownloads.Status progress = downloads.status(part);
            if (progress == null) continue;
            if (translation.installed(part)) {
                downloads.remove(part, progress.id());
            } else if (progress.file() != null) {
                installModel(progress.file(), () -> downloads.remove(part, progress.id()));
                return;
            } else if (progress.stage() == ModelDownloads.MISSING
                    || progress.stage() == android.app.DownloadManager.STATUS_FAILED
                    || progress.stage() == android.app.DownloadManager.STATUS_SUCCESSFUL) {
                downloads.remove(part, progress.id());
                status.setText("Загрузка файла прервана. Нажмите «Скачать модель перевода» для повтора.");
            } else {
                pending = true;
                copied += Math.max(0, progress.bytes());
            }
        }
        if (pending) {
            status.setText(getString(R.string.model_download_progress, copied / 1_000_000));
            main.postDelayed(pollDownloads, 1500);
        }
    }

    private void openLink(String link) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(link)));
        } catch (android.content.ActivityNotFoundException e) {
            status.setText("На устройстве нет браузера для скачивания.");
        }
    }

    private void pickModel() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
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
        installModel(uri, () -> {});
    }

    private void installModel(Uri uri, Runnable cleanup) {
        importing = true;
        refreshModelControls();
        status.setText("Установка локальной модели…");
        translation.install(uri, ok -> {
            cleanup.run();
            if (destroyed) return;
            importing = false;
            refreshModelControls();
            if (ok) checkDownloads();
            else status.setText("Не удалось установить модель. Проверьте файл и свободное место.");
        });
    }

    @Override
    protected void onStart() {
        super.onStart();
        visible = true;
        if (reopenVoiceEngine) {
            reopenVoiceEngine = false;
            initializeVoiceEngine();
        }
        if (!importing) refreshModelControls();
        checkDownloads();
    }

    @Override
    protected void onStop() {
        visible = false;
        main.removeCallbacks(pollDownloads);
        pipeline.stop();
        translation.releaseMemory();
        clearDialogue();
        if (!importing) refreshModelControls();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        pipeline.stop();
        if (tts != null) tts.shutdown();
        speech.close();
        translation.close();
        main.removeCallbacksAndMessages(null);
        super.onDestroy();
    }

    private void requestStart(boolean manually) {
        if (localVoice("ru") == null) {
            status.setText("Установите русский офлайн-голос в настройках синтеза речи.");
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            chooseManually = manually;
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, MICROPHONE);
            return;
        }
        if (manually) showTargetChoices();
        else selectTarget();
    }

    private void showTargetChoices() {
        pipeline.stop();
        clearDialogue();
        String[] choices = {"zh", "en", "kk"};
        new android.app.AlertDialog.Builder(this)
                .setTitle("На какой язык переводить?")
                .setItems(new String[]{"Китайский", "Английский", "Казахский"},
                        (dialog, which) -> selectVoice(choices[which]))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void selectVoice(String language) {
        if (localVoice(language) == null) {
            status.setText("Установите офлайн-голос для выбранного языка в настройках синтеза речи.");
        } else {
            begin(language);
        }
    }

    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != MICROPHONE) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) requestStart(chooseManually);
        else status.setText("Чтобы начать разговор, разрешите доступ к микрофону.");
    }

    private void selectTarget() {
        if (!visible) return;
        pipeline.stop();
        clearDialogue();
        status.setText("Скажите: «Переводи на китайский», «на английский» или «на казахский».");
        play("На какой язык переводить?", "ru", () -> speech.listenForTarget(choice -> {
            stopListening();
            String selected = choice == null || !"ru".equals(choice.language())
                    ? null : DialogueLanguages.targetCommand(choice.text(), true);
            if (selected == null) {
                status.setText("Язык не распознан. Повторите команду или выберите язык вручную.");
            } else {
                selectVoice(selected);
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

    @Override
    public void listen(long token, String sourceHint) {
        boolean peer = "auto".equals(sourceHint);
        updateTurnControls(false);
        status.setText(peer ? "Слушаю собеседника…" : "Говорите по-русски…");
        String hint = peer ? confirmedPeerLanguage : "ru";
        confirmedPeerLanguage = null;
        speech.listen(hint, result -> {
            String text = result == null ? null : result.text();
            detectedLanguage = result == null ? null : result.language();
            if (!peer && text != null && !"ru".equals(detectedLanguage)) {
                if (pipeline.pauseInput()) {
                    updateTurnControls(true);
                    status.setText("На своей очереди говорите по-русски.");
                }
                return;
            }
            if (!peer && text != null) {
                if (DialogueLanguages.stopCommand(text)) {
                    pipeline.stop();
                    clearDialogue();
                    status.setText("Разговор остановлен.");
                    return;
                }
                if (DialogueLanguages.repeatCommand(text) && lastText != null) {
                    repeatTranslation();
                    return;
                }
                String selected = DialogueLanguages.targetCommand(text, false);
                if (selected != null) {
                    pipeline.stop();
                    clearDialogue();
                    if (localVoice(selected) == null) {
                        status.setText("Офлайн-голос для выбранного языка недоступен.");
                    } else {
                        begin(selected);
                    }
                    return;
                }
            }
            if (peer && text != null && detectedLanguage == null) {
                if (pipeline.pauseInput()) {
                    updateTurnControls(true);
                    status.setText("Повторите полной фразой или подтвердите язык ответа.");
                    confirmPeerLanguage.setText("Ответ: " + DialogueLanguages.name(target));
                    confirmPeerLanguage.setVisibility(View.VISIBLE);
                }
                return;
            }
            if (text == null) {
                if (pipeline.pauseInput()) {
                    updateTurnControls(true);
                    status.setText("Повторите реплику короткой фразой и сделайте паузу.");
                }
                return;
            }
            pipeline.finalSpeech(token, text);
        }, () -> pipeline.listenFailed(token));
    }

    @Override
    public void stopListening() {
        speech.stop();
    }

    @Override
    public void translate(DialogueSession.Ticket ticket, String text) {
        String source = "auto".equals(ticket.sourceHint()) ? detectedLanguage : ticket.sourceHint();
        updateTurnControls(false);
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
        play(translatedText, ticket.target(), () -> {
            lastText = translatedText;
            lastLanguage = ticket.target();
            pipeline.spoken(ticket);
        });
    }

    private Voice localVoice(String language) {
        if (!voiceReady) return null;
        var voices = tts.getVoices();
        if (voices == null) return null;
        return voices.stream()
                .filter(v -> !v.isNetworkConnectionRequired() && language.equals(DialogueLanguages.fromTag(v.getLocale().toLanguageTag())))
                .filter(v -> !(v.getFeatures() != null && v.getFeatures().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED)))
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
        translation.cancelPending();
        try {
            stopListening();
        } finally {
            if (voiceReady) tts.stop();
        }
    }

    @Override
    public void error(String code) {
        updateTurnControls(false);
        status.setText(switch (code) {
            case "LISTEN_FAILURE" -> "Локальное распознавание недоступно. Проверьте разрешение на микрофон и повторите.";
            case "TRANSLATION_FAILURE" -> "Модель не смогла перевести фразу. Попробуйте более короткую реплику.";
            case "SPEECH_FAILURE" -> "Офлайн-озвучка недоступна. Проверьте голос в системных настройках.";
            default -> "Разговор прерван. Нажмите «Начать разговор», чтобы повторить.";
        });
    }
}
