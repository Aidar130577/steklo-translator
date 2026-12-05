package kz.translator.probe;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class PersonalDictionary {
    static final int LIMIT = 240;
    private static final char SEPARATOR = '\n';
    private final SharedPreferences entries;

    PersonalDictionary(Context context) {
        entries = context.getSharedPreferences("personal_dictionary", Context.MODE_PRIVATE);
    }

    private static String key(String source, String target, String text) {
        String normalized = Normalizer.normalize(text, Normalizer.Form.NFKC)
                .trim().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        return source + SEPARATOR + target + SEPARATOR + normalized;
    }

    String find(String source, String target, String text) {
        if (source == null || target == null || text == null || text.length() > LIMIT) return null;
        return entries.getString(key(source, target, text), null);
    }

    boolean put(String source, String target, String text, String translation) {
        if (source.equals(target) || text.trim().isEmpty() || translation.trim().isEmpty()
                || text.length() > LIMIT || translation.length() > LIMIT) return false;
        entries.edit().putString(key(source, target, text), translation.trim()).apply();
        return true;
    }

    List<Entry> list() {
        ArrayList<Entry> result = new ArrayList<>();
        entries.getAll().forEach((key, value) -> {
            String[] parts = key.split("\\n", 3);
            if (parts.length == 3 && value instanceof String translation) {
                result.add(new Entry(parts[0], parts[1], parts[2], translation));
            }
        });
        result.sort(java.util.Comparator.comparing(Entry::text));
        return result;
    }

    void remove(Entry entry) {
        entries.edit().remove(key(entry.source(), entry.target(), entry.text())).apply();
    }

    record Entry(String source, String target, String text, String translation) {}
}
