package kz.translator.core;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

public final class TradeText {
    private static final Pattern NUMBERS = Pattern.compile("[0-9]+(?:[.,   ][0-9]+)*");
    private static final Pattern GROUPED = Pattern.compile("[0-9]{1,3}(?:[.,   ][0-9]{3})+");
    private static final Pattern UNIT_PRICE = Pattern.compile(
            "(?iu)(короб(?:ок|ки|ку)|ящик(?:ов|а)?)\\s+по\\s+([0-9][0-9 .,“”]*\\s*(?:тенге|рублей|юаней|долларов))(?!\\s+за)");

    private TradeText() {}

    public static String expandRussianUnitPrice(String source, String text) {
        if (!"ru".equals(source)) return text;
        return UNIT_PRICE.matcher(text).replaceAll("$1. Цена за одну коробку: $2");
    }

    public static boolean preservesDigits(String source, String result) {
        return result != null && !result.trim().isEmpty() && numbers(source).equals(numbers(result));
    }

    private static List<String> numbers(String text) {
        var matcher = NUMBERS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC));
        List<String> result = new ArrayList<>();
        while (matcher.find()) {
            String value = matcher.group();
            result.add(GROUPED.matcher(value).matches() ? value.replaceAll("[^0-9]", "")
                    : value.replace(',', '.'));
        }
        Collections.sort(result);
        return result;
    }
}
