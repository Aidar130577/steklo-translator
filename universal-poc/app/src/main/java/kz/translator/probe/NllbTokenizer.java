package kz.translator.probe;

import android.content.res.AssetManager;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class NllbTokenizer {
    static final int END = 2;
    private static final int UNKNOWN = 3;
    private static final int MAX_INPUT_TOKENS = 180;
    private static final char SPACE = '▁';

    private final Map<String, Integer> vocabulary = new HashMap<>();
    private final Map<Integer, String> pieces = new HashMap<>();
    private final Map<String, Integer> mergeRank = new HashMap<>();

    NllbTokenizer(AssetManager assets) throws IOException, JSONException {
        JSONObject model;
        try (InputStream input = assets.open("nllb-tokenizer.json");
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[16 * 1024];
            int count;
            while ((count = input.read(buffer)) != -1) bytes.write(buffer, 0, count);
            model = new JSONObject(bytes.toString(StandardCharsets.UTF_8.name())).getJSONObject("model");
        }
        JSONObject vocab = model.getJSONObject("vocab");
        for (var keys = vocab.keys(); keys.hasNext(); ) {
            String piece = keys.next();
            int id = vocab.getInt(piece);
            vocabulary.put(piece, id);
            pieces.put(id, piece);
        }
        JSONArray merges = model.getJSONArray("merges");
        for (int i = 0; i < merges.length(); i++) {
            String pair = merges.getString(i);
            if (vocabulary.containsKey(pair.replace(" ", ""))) mergeRank.put(pair, i);
        }
    }

    static int language(String tag) {
        return switch (tag) {
            case "en" -> 256047;
            case "kk" -> 256089;
            case "ru" -> 256147;
            case "zh" -> 256200;
            default -> throw new IllegalArgumentException("Unsupported language");
        };
    }

    long[] encode(String text, String source) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC).trim();
        ArrayList<Integer> tokens = new ArrayList<>();
        tokens.add(language(source));
        for (String word : normalized.split("[\\s\\p{Z}]+")) {
            ArrayList<String> parts = new ArrayList<>();
            parts.add(String.valueOf(SPACE));
            for (int offset = 0; offset < word.length(); ) {
                int cp = word.codePointAt(offset);
                int next = offset + Character.charCount(cp);
                parts.add(word.substring(offset, next));
                offset = next;
            }
            merge(parts);
            for (String part : parts) {
                int id = vocabulary.getOrDefault(part, UNKNOWN);
                if (id != UNKNOWN || tokens.get(tokens.size() - 1) != UNKNOWN) tokens.add(id);
            }
        }
        tokens.add(END);
        if (tokens.size() <= 2 || tokens.size() > MAX_INPUT_TOKENS) {
            throw new IllegalArgumentException("Utterance length unsupported");
        }
        return tokens.stream().mapToLong(Integer::longValue).toArray();
    }

    private void merge(ArrayList<String> parts) {
        while (parts.size() > 1) {
            int best = Integer.MAX_VALUE;
            int first = -1;
            for (int i = 0; i + 1 < parts.size(); i++) {
                int rank = mergeRank.getOrDefault(parts.get(i) + " " + parts.get(i + 1), Integer.MAX_VALUE);
                if (rank < best) {
                    best = rank;
                    first = i;
                }
            }
            if (first < 0) return;
            parts.set(first, parts.get(first) + parts.remove(first + 1));
        }
    }

    String decode(List<Integer> ids) {
        StringBuilder text = new StringBuilder();
        for (int id : ids) {
            if (id <= UNKNOWN || id >= 256001) continue;
            String piece = pieces.get(id);
            if (piece != null) text.append(piece);
        }
        return text.toString().replace(SPACE, ' ').trim();
    }
}
