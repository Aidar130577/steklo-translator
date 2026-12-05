package kz.translator.core;

/** Pure state machine; asynchronous callbacks must carry the issued ticket. */
public final class DialogueSession {
    public enum State { IDLE, LISTEN_OWNER, LISTEN_PEER, TRANSLATING, SPEAKING }
    public record Ticket(long generation, long segment, String sourceHint, String target) {}
    private State state = State.IDLE;
    private long generation, segment;
    private boolean ownerTurn = true;
    private String target;
    private Ticket pending;
    public synchronized State state() { return state; }
    public synchronized void start(String language) {
        if (language == null || language.trim().isEmpty() || language.equalsIgnoreCase("auto"))
            throw new IllegalArgumentException("Explicit target language required");
        generation++; segment = 0; target = language; pending = null;
        ownerTurn = true; state = State.LISTEN_OWNER;
    }
    public synchronized void stop() {
        generation++; pending = null; target = null; state = State.IDLE;
    }
    public synchronized boolean chooseSpeaker(boolean owner) {
        if (state != State.LISTEN_OWNER && state != State.LISTEN_PEER) return false;
        ownerTurn = owner;
        state = owner ? State.LISTEN_OWNER : State.LISTEN_PEER;
        return true;
    }
    public synchronized Ticket acceptFinalSpeech() {
        if (state != State.LISTEN_OWNER && state != State.LISTEN_PEER) return null;
        pending = new Ticket(generation, ++segment, ownerTurn ? "ru" : "auto", ownerTurn ? target : "ru");
        state = State.TRANSLATING; return pending;
    }
    private boolean matches(Ticket ticket) { return ticket != null && ticket.equals(pending); }
    public synchronized boolean translationReady(Ticket ticket) {
        if (state != State.TRANSLATING || !matches(ticket)) return false;
        state = State.SPEAKING; return true;
    }
    public synchronized boolean speechFinished(Ticket ticket) {
        if (state != State.SPEAKING || !matches(ticket)) return false;
        pending = null; ownerTurn = !ownerTurn;
        state = ownerTurn ? State.LISTEN_OWNER : State.LISTEN_PEER; return true;
    }
    public synchronized boolean fail(Ticket ticket) {
        if (!matches(ticket) || (state != State.TRANSLATING && state != State.SPEAKING)) return false;
        pending = null; state = ownerTurn ? State.LISTEN_OWNER : State.LISTEN_PEER; return true;
    }
}
