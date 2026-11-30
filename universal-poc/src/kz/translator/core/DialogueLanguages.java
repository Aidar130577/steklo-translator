package kz.translator.core;

import java.util.Locale;

public final class DialogueLanguages {
    private DialogueLanguages() {}

    public static String fromTag(String tag) {
        if (tag == null) return null;
        return switch (Locale.forLanguageTag(tag).getLanguage()) {
            case "ru" -> "ru";
            case "zh", "cmn" -> "zh";
            case "en" -> "en";
            case "kk" -> "kk";
            default -> null;
        };
    }

    public static String locale(String language) {
        return switch (language) {
            case "ru" -> "ru-RU";
            case "zh" -> "zh-CN";
            case "en" -> "en-US";
            case "kk" -> "kk-KZ";
            default -> throw new IllegalArgumentException("Unsupported language");
        };
    }

    public static String name(String language) {
        return switch (language) {
            case "ru" -> "Русский";
            case "zh" -> "Китайский";
            case "en" -> "Английский";
            case "kk" -> "Казахский";
            default -> throw new IllegalArgumentException("Unsupported language");
        };
    }

    public static String englishName(String language) {
        return switch (language) {
            case "ru" -> "Russian";
            case "zh" -> "Simplified Mandarin Chinese";
            case "en" -> "English";
            case "kk" -> "Kazakh (Cyrillic)";
            default -> throw new IllegalArgumentException("Unsupported language");
        };
    }

    private static String normalize(String text) {
        return text.trim().toLowerCase(Locale.ROOT).replaceAll("[.!?…]+$", "").trim()
                .replaceAll("\\s+", " ");
    }

    public static String targetCommand(String text, boolean setup) {
        String command = normalize(text);
        String language = command.replaceFirst("^(переводи|переводить|переводим|теперь) на ", "");
        if (setup) language = language.replaceFirst("^на ", "");
        if (!setup && language.equals(command)) return null;
        return switch (language) {
            case "китайский" -> "zh";
            case "английский" -> "en";
            case "казахский" -> "kk";
            default -> null;
        };
    }

    public static boolean repeatCommand(String text) {
        return "повтори перевод".equals(normalize(text));
    }

    public static boolean stopCommand(String text) {
        return "останови перевод".equals(normalize(text));
    }
}
