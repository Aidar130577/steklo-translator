package kz.translator.core;

import java.util.Objects;

public final class DialogueLanguagesTest {
    public static void main(String[] args) {
        check("zh", DialogueLanguages.targetCommand("  Переводи на китайский!", true));
        check("en", DialogueLanguages.targetCommand("на английский", true));
        check("kk", DialogueLanguages.targetCommand("Теперь на казахский", false));
        check(null, DialogueLanguages.targetCommand("китайский", false));
        check(null, DialogueLanguages.targetCommand("переводи на испанский", true));
        check(null, DialogueLanguages.targetCommand("переводи на китайский язык завтра", false));
        check(true, DialogueLanguages.stopCommand("Останови перевод."));
        check(false, DialogueLanguages.stopCommand("Он сказал: останови перевод"));
        check("zh", DialogueLanguages.fromTag("zh-Hans-CN"));
        check("kk", DialogueLanguages.fromTag("kk-KZ"));
        check("en", DialogueLanguages.fromTag("en-GB"));
        check("ru", DialogueLanguages.fromTag("ru-RU"));
        check(null, DialogueLanguages.fromTag("uk-UA"));
        check(null, DialogueLanguages.fromTag(null));
        check("zh", DialogueLanguages.fromTag("cmn-CN"));
        check(true, DialogueLanguages.repeatCommand("Повтори перевод."));
        check(false, DialogueLanguages.repeatCommand("Не повтори перевод"));
        check(null, DialogueLanguages.targetCommand(null, true));
        check(null, DialogueLanguages.targetCommand(null, false));
        check(false, DialogueLanguages.stopCommand(null));
        check(false, DialogueLanguages.repeatCommand(null));
        System.out.println("PASS: 21 language checks");
    }

    private static void check(Object expected, Object actual) {
        if (!Objects.equals(expected, actual)) throw new AssertionError(expected + " != " + actual);
    }
}
