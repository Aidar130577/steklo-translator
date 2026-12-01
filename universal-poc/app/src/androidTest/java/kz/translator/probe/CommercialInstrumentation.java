package kz.translator.probe;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;
import java.io.File;
import java.util.concurrent.atomic.AtomicBoolean;
import kz.translator.core.TradeText;

public final class CommercialInstrumentation extends Instrumentation {
    @Override
    public void onCreate(Bundle arguments) {
        super.onCreate(arguments);
        start();
    }

    @Override
    public void onStart() {
        Bundle results = new Bundle();
        try {
            testOfflineRoutes();
            results.putString("stream", "\nPASS: six offline routes and missing-model recovery on Android\n");
            finish(Activity.RESULT_OK, results);
        } catch (Exception | AssertionError | LinkageError e) {
            results.putString("stream", "\nFAIL: " + android.util.Log.getStackTraceString(e));
            finish(Activity.RESULT_CANCELED, results);
        }
    }

    private void testOfflineRoutes() throws Exception {
        var context = getTargetContext();
        var directory = new File(context.getFilesDir(), "commercial-smoke");
        var available = new AtomicBoolean();
        try (var translator = new CommercialTranslator(context.getAssets(), part ->
                new File(directory, available.get() ? part.filename : "not-present"))) {
            try {
                translator.translate("ru", "kk", "Мне нужно 35 коробок.", () -> false);
                throw new AssertionError("missing weight should fail");
            } catch (java.io.IOException expected) {
                available.set(true);
            }
            String[][] tests = {
                    {"ru", "en", "Я куплю десять коробок.", "ten"},
                    {"en", "ru", "I will buy ten boxes.", "десять"},
                    {"ru", "zh", "Мне нужно 35 коробок по 4200 тенге.", "每"},
                    {"zh", "ru", "我需要35个箱子，每个4200坚戈。", "тенге"},
                    {"ru", "kk", "Мне нужно 35 коробок по 4200 тенге.", "теңге"},
                    {"kk", "ru", "Мен он қорап сатып алмаймын.", "не куплю"},
                    {"ru", "zh", "Нужны 5 кг риса и 20 коробок.", "公斤"},
                    {"zh", "ru", "不要买这个。", "Не покуп"}
            };
            for (var row : tests) {
                String out = translator.translate(row[0], row[1], row[2], () -> false);
                if (!TradeText.preservesTradeValues(row[2], out) || !out.contains(row[3])) {
                    throw new AssertionError(row[0] + " -> " + row[1] + ": " + out);
                }
            }
        }
    }
}
