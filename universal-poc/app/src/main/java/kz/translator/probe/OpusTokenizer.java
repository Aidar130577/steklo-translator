package kz.translator.probe;

import android.content.res.AssetManager;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class OpusTokenizer {
    private record Piece(int id, double score) {}
    private final Map<String, Piece> pieces = new HashMap<>();
    private final Map<Integer, String> words = new HashMap<>();
    private final int unknown;
    final int end;
    final int pad;
    private int maxPieceLength;

    OpusTokenizer(AssetManager assets, String pair) throws IOException, JSONException {
        JSONObject data;
        try (InputStream stream = assets.open("opus-" + pair + ".json");
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            byte[] chunk = new byte[8192];
            for (int n; (n = stream.read(chunk)) != -1; ) bytes.write(chunk, 0, n);
            data = new JSONObject(bytes.toString("UTF-8"));
        }
        JSONObject vocab = data.getJSONObject("vocab");
        unknown = vocab.getInt("<unk>");
        end = vocab.getInt("</s>");
        pad = vocab.getInt("<pad>");
        var keys = vocab.keys();
        while (keys.hasNext()) {
            String word = keys.next();
            words.put(vocab.getInt(word), word);
        }
        JSONArray source = data.getJSONArray("source");
        for (int i = 0; i < source.length(); i++) {
            JSONArray pairEntry = source.getJSONArray(i);
            String token = pairEntry.getString(0);
            int id = vocab.optInt(token, unknown);
            if (id == unknown || id == end || id == pad) continue;
            maxPieceLength = Math.max(maxPieceLength, token.length());
            pieces.put(token, new Piece(id, pairEntry.getDouble(1)));
        }
    }

    long[] encode(String text) {
        String normalized = "▁" + Normalizer.normalize(text, Normalizer.Form.NFKC)
                .trim().replaceAll("[\\s\\p{Z}]+", "▁");
        int length = normalized.length();
        double[] score = new double[length + 1];
        Arrays.fill(score, Double.NEGATIVE_INFINITY);
        score[0] = 0;
        int[] previous = new int[length + 1];
        int[] ids = new int[length + 1];
        for (int i = 0; i < length; i++) {
            if (!Double.isFinite(score[i])) continue;
            int afterOne = i + Character.charCount(normalized.codePointAt(i));
            boolean single = false;
            for (int j = afterOne; j <= length && j - i <= maxPieceLength;
                 j += j == length ? 1 : Character.charCount(normalized.codePointAt(j))) {
                Piece piece = pieces.get(normalized.substring(i, j));
                if (piece == null) continue;
                if (j == afterOne) single = true;
                update(j, i, piece.id(), score[i] + piece.score(), score, previous, ids);
            }
            if (!single) update(afterOne, i, unknown, score[i] - 40, score, previous, ids);
        }
        long[] tokens = new long[length + 1];
        int start = tokens.length - 1;
        tokens[start] = end;
        for (int i = length; i > 0; i = previous[i]) tokens[--start] = ids[i];
        if (tokens.length - start > 180) throw new IllegalArgumentException("Utterance too long");
        return Arrays.copyOfRange(tokens, start, tokens.length);
    }

    private static void update(int to, int from, int id, double value, double[] score,
                               int[] previous, int[] ids) {
        if (value <= score[to]) return;
        score[to] = value;
        previous[to] = from;
        ids[to] = id;
    }

    String decode(List<Integer> ids) {
        StringBuilder output = new StringBuilder();
        for (int id : ids) {
            if (id == unknown) return null;
            String token = words.get(id);
            if (token != null && id != pad && id != end) output.append(token);
        }
        return output.toString().replace('▁', ' ').trim();
    }
}
