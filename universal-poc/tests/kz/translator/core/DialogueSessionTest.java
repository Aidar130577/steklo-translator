package kz.translator.core;

public final class DialogueSessionTest {
    static int checks;
    static void check(boolean ok) { checks++; if (!ok) throw new AssertionError("check " + checks); }
    public static void main(String[] args) {
        var d = new DialogueSession();
        check(d.state() == DialogueSession.State.IDLE);
        check(d.acceptFinalSpeech() == null);
        d.start("zh"); check(d.state() == DialogueSession.State.LISTEN_OWNER);
        var a = d.acceptFinalSpeech(); check(a.sourceHint().equals("ru")); check(a.target().equals("zh"));
        check(d.acceptFinalSpeech() == null); check(!d.speechFinished(a));
        check(d.translationReady(a)); check(d.acceptFinalSpeech() == null); check(!d.translationReady(a));
        check(d.speechFinished(a)); check(!d.speechFinished(a));
        check(d.state() == DialogueSession.State.LISTEN_PEER);
        var b = d.acceptFinalSpeech(); check(b.sourceHint().equals("auto")); check(b.target().equals("ru"));
        check(!d.translationReady(a)); check(d.fail(b)); check(d.state() == DialogueSession.State.LISTEN_PEER);
        var c = d.acceptFinalSpeech(); check(!c.equals(b)); check(d.translationReady(c)); check(d.speechFinished(c));
        check(d.state() == DialogueSession.State.LISTEN_OWNER);
        var old = d.acceptFinalSpeech(); d.stop(); check(!d.translationReady(old)); check(d.acceptFinalSpeech() == null);
        d.start("en"); var next = d.acceptFinalSpeech(); check(next.target().equals("en")); check(!d.translationReady(old));
        check(d.translationReady(next)); d.start("kk"); check(!d.speechFinished(next)); check(d.state() == DialogueSession.State.LISTEN_OWNER);
        try { d.start("auto"); throw new AssertionError(); } catch (IllegalArgumentException expected) { checks++; }
        System.out.println("PASS: " + checks + " checks");
    }
}
