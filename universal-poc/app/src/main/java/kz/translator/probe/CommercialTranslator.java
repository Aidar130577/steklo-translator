package kz.translator.probe;

import android.content.res.AssetManager;
import ai.onnxruntime.OrtException;
import org.json.JSONException;
import java.io.File;
import java.io.IOException;
import java.util.function.BooleanSupplier;
import java.util.function.Function;

import kz.translator.core.TradeText;
import kz.translator.probe.LocalTranslation.ModelFile;

final class CommercialTranslator implements AutoCloseable {
    private final AssetManager assets;
    private final Function<ModelFile, File> files;
    private String loaded;
    private OpusTranslator opus;
    private KazRush kazakh;

    CommercialTranslator(AssetManager assets, Function<ModelFile, File> files) {
        this.assets = assets;
        this.files = files;
    }

    String translate(String source, String target, String text, BooleanSupplier cancelled)
            throws IOException, JSONException, OrtException {
        if (cancelled.getAsBoolean()) return null;
        String middle = null;
        if (source.equals("kk") && !target.equals("ru") || target.equals("kk") && !source.equals("ru")) middle = "ru";
        else if (!source.equals("en") && !target.equals("en") && !source.equals("kk") && !target.equals("kk")) middle = "en";
        String prepared = TradeText.expandRussianUnitPrice(source, text);
        String result;
        if (middle == null) {
            result = direct(source, target, prepared, cancelled);
        } else {
            String first = translate(source, middle, prepared, cancelled);
            result = first == null ? null : translate(middle, target, first, cancelled);
        }
        return TradeText.preservesTradeValues(prepared, result) ? result : null;
    }

    private String direct(String source, String target, String text, BooleanSupplier cancelled)
            throws IOException, JSONException, OrtException {
        if (cancelled.getAsBoolean()) return null;
        String pair = source + "-" + target;
        String key = pair.replace('-', '_').toUpperCase(java.util.Locale.ROOT);
        if (!pair.equals(loaded)) {
            close();
            if (source.equals("kk") || target.equals("kk")) {
                kazakh = new KazRush(files.apply(ModelFile.valueOf(key + "_GGUF")));
            } else {
                opus = new OpusTranslator(assets, pair, files.apply(ModelFile.valueOf(key + "_ENC")),
                        files.apply(ModelFile.valueOf(key + "_DEC")));
            }
            loaded = pair;
        }
        return kazakh == null ? opus.translate(text, cancelled) : kazakh.translate(text);
    }

    @Override
    public void close() throws OrtException {
        loaded = null;
        try {
            if (opus != null) opus.close();
        } finally {
            opus = null;
            if (kazakh != null) kazakh.close();
            kazakh = null;
        }
    }
}
