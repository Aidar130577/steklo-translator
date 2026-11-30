package kz.translator.core;
public final class DialoguePipelineTest {
    private static int checks;
    private static void check(boolean value) { if (!value) throw new AssertionError("check " + (checks+1)); checks++; }
    static final class Fake implements DialoguePipeline.Ports {
        long token; String hint, error; boolean mic, speaking, failStop; int translations, speeches;
        DialogueSession.Ticket ticket;
        public void listen(long token, String hint) { check(!speaking && !mic); this.token=token; this.hint=hint; mic=true; }
        public void stopListening() { if (failStop) throw new IllegalStateException(); mic=false; }
        public void translate(DialogueSession.Ticket ticket, String text) { check(!mic); this.ticket=ticket; translations++; }
        public void speak(DialogueSession.Ticket ticket, String text) { check(!mic); speaking=true; speeches++; }
        public void cancelAll() { mic=false; speaking=false; }
        public void error(String code) { error=code; }
    }
    public static void main(String[] args) {
        Fake f=new Fake(); DialoguePipeline p=new DialoguePipeline(f);
        p.start("zh"); check(f.mic && f.hint.equals("ru")); long a=f.token;
        p.finalSpeech(a," "); check(f.token!=a && f.translations==0);
        p.finalSpeech(a,"old"); check(f.translations==0);
        long b=f.token; p.finalSpeech(b,"hello"); var first=f.ticket;
        check(!f.mic && first.target().equals("zh") && f.translations==1);
        p.finalSpeech(b,"duplicate"); check(f.translations==1);
        p.spoken(first); check(!f.mic); p.translated(first,"你好"); check(f.speaking && !f.mic);
        p.translated(first,"duplicate"); check(f.speeches==1);
        f.speaking=false; p.spoken(first); check(f.mic && f.hint.equals("auto"));
        p.finalSpeech(f.token,"你好"); var second=f.ticket; check(second.target().equals("ru") && second.sourceHint().equals("auto"));
        p.translated(first,"stale"); check(f.speeches==1);
        p.translated(second,"привет"); check(f.speaking);
        p.failed(second,"TTS_ERROR"); check(p.state()==DialogueSession.State.IDLE && !f.mic && !f.speaking && f.error.equals("TTS_ERROR"));
        p.start("kk"); p.translated(second,"stale"); check(f.mic && f.speeches==2);
        long pausedToken = f.token;
        check(p.pauseInput() && !f.mic);
        p.finalSpeech(pausedToken, "stale");
        check(f.translations == 2 && !f.mic);
        p.resumeInput();
        check(f.mic && f.token != pausedToken && f.hint.equals("ru"));
        p.chooseSpeaker(false);
        check(f.mic && f.hint.equals("auto"));
        f.failStop=true; p.finalSpeech(f.token,"test"); check(!f.mic && p.state()==DialogueSession.State.IDLE && f.error.equals("MIC_STOP"));
        System.out.println("PASS: " + checks + " checks");
    }
}
