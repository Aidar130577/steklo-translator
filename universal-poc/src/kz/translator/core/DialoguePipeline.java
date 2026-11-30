package kz.translator.core;

/**
 * Local dialogue coordinator. Invoke every method on one serialized event loop.
 * Ports must return promptly, enqueue callbacks (never call back inline), and
 * attach the supplied token/ticket. stopListening must close the microphone
 * before returning. No audio/text is stored by this class.
 */
public final class DialoguePipeline {
    public interface Ports {
        void listen(long token, String sourceHint);
        void stopListening();
        void translate(DialogueSession.Ticket ticket, String text);
        void speak(DialogueSession.Ticket ticket, String translatedText);
        void cancelAll();
        void error(String code);
    }
    private final DialogueSession session = new DialogueSession();
    private final Ports ports;
    private long nextToken, activeListen;
    private DialogueSession.Ticket activeTicket;
    public DialoguePipeline(Ports ports) {
        this.ports = java.util.Objects.requireNonNull(ports);
    }
    public DialogueSession.State state() { return session.state(); }
    public void start(String target) {
        if (!("zh".equals(target) || "en".equals(target) || "kk".equals(target)))
            throw new IllegalArgumentException("Unsupported target");
        stop();
        session.start(target);
        listen();
    }
    public void stop() {
        activeListen = 0;
        activeTicket = null;
        session.stop();
        ports.cancelAll();
    }
    private void abort(String code) {
        try { stop(); } finally { ports.error(code); }
    }
    private void listen() {
        activeListen = ++nextToken;
        try {
            ports.listen(activeListen, state() == DialogueSession.State.LISTEN_OWNER ? "ru" : "auto");
        } catch (RuntimeException e) { abort("LISTEN_START"); }
    }
    private boolean waitingForSpeech() {
        return state() == DialogueSession.State.LISTEN_OWNER || state() == DialogueSession.State.LISTEN_PEER;
    }
    public boolean pauseInput() {
        if (!waitingForSpeech()) return false;
        activeListen = 0;
        try {
            ports.stopListening();
            return true;
        } catch (RuntimeException e) {
            abort("MIC_STOP");
            return false;
        }
    }
    public void resumeInput() {
        if (waitingForSpeech() && activeListen == 0) listen();
    }
    public void chooseSpeaker(boolean owner) {
        if (pauseInput() && session.chooseSpeaker(owner)) resumeInput();
    }
    public void finalSpeech(long token, String text) {
        if (activeListen == 0 || token != activeListen) return;
        activeListen = 0;
        try { ports.stopListening(); }
        catch (RuntimeException e) { abort("MIC_STOP"); return; }
        if (text == null || text.trim().isEmpty()) { listen(); return; }
        activeTicket = session.acceptFinalSpeech();
        if (activeTicket == null) { abort("SESSION_STATE"); return; }
        try { ports.translate(activeTicket, text); }
        catch (RuntimeException e) { abort("TRANSLATE_START"); }
    }
    private boolean matches(DialogueSession.Ticket ticket) {
        return ticket != null && ticket.equals(activeTicket);
    }
    public void translated(DialogueSession.Ticket ticket, String text) {
        if (!matches(ticket) || state() != DialogueSession.State.TRANSLATING) return;
        if (text == null || text.trim().isEmpty()) { failed(ticket, "EMPTY_TRANSLATION"); return; }
        if (!session.translationReady(ticket)) return;
        try { ports.speak(ticket, text); }
        catch (RuntimeException e) { abort("SPEAK_START"); }
    }
    public void spoken(DialogueSession.Ticket ticket) {
        if (!matches(ticket) || !session.speechFinished(ticket)) return;
        activeTicket = null;
        listen();
    }
    public void failed(DialogueSession.Ticket ticket, String code) {
        if (!matches(ticket)) return;
        // Abort rather than reopen the microphone while a failed TTS might still play.
        abort(code == null ? "ENGINE_FAILURE" : code);
    }
    public void listenFailed(long token) {
        if (activeListen != 0 && token == activeListen) abort("LISTEN_FAILURE");
    }
}
