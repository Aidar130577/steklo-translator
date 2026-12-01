package kz.translator.core;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.Pattern;

public final class TradeText {
    private static final Pattern NUMBERS = Pattern.compile("[0-9]+(?:[.,   ][0-9]+)*");
    private static final Pattern GROUPED = Pattern.compile("[0-9]{1,3}(?:[.,   ][0-9]{3})+");
    private static final String PRICE = "\\s+по\\s+([0-9][0-9 .,“”]*\\s*(?:тенге|рублей|юаней|долларов))(?!\\s+за)";
    private static final Pattern BOX_PRICE = unicodePattern("(короб(?:ок|ки|ку))" + PRICE);
    private static final Pattern CRATE_PRICE = unicodePattern("(ящик(?:ов|а)?)" + PRICE);
    private static final Pattern[] UNITS = {
            unicodePattern("₸|тенге|теңге|(?<![\\p{L}])(?:tenge|kzt)(?![\\p{L}])|坚戈"),
            unicodePattern("₽|рубл[яьеё]|рубль|(?<![\\p{L}])(?:rubles?|roubles?|rub)(?![\\p{L}])|卢布"),
            unicodePattern("\\$|доллар|(?<![\\p{L}])(?:dollars?|usd)(?![\\p{L}])|美元"),
            unicodePattern("юан[ьяей]|(?<![\\p{L}])(?:yuan|cny)(?![\\p{L}])|人民币|[0-9]\\s*元"),
            unicodePattern("(?<![\\p{L}])(?:кг|kg|kilos?|kilograms?|килограмм[а-я]*)(?![\\p{L}])|公斤|千克"),
            unicodePattern("(?<![\\p{L}])(?:см|cm|centimet[er]{2}s?|сантиметр[а-я]*)(?![\\p{L}])|厘米"),
            unicodePattern("м²|m²|квадратн[а-я]+ метр|square met(?:er|re)|平方米")
    };

    private TradeText() {}

    private static Pattern unicodePattern(String pattern) {
        return Pattern.compile(pattern, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    public static String prepare(String source, String text) {
        if ("zh".equals(source) && (text.matches("不要买这个[。.!！]?")
                || text.matches("请不要买这个[。.!！]?"))) {
            return text.replace("买这个", "购买这件商品");
        }
        if (!"ru".equals(source)) return text;
        String boxes = BOX_PRICE.matcher(text).replaceAll("$1. Цена за одну коробку: $2");
        return CRATE_PRICE.matcher(boxes).replaceAll("$1. Цена за один ящик: $2");
    }

    public static boolean preservesDigits(String source, String result) {
        return result != null && !result.trim().isEmpty() && numbers(source).equals(numbers(result));
    }

    public static boolean preservesTradeValues(String source, String result) {
        if (!preservesDigits(source, result)) return false;
        // Conservative guard: reject reordered trade values rather than silently swapping price and quantity.
        if (!orderedNumbers(source).equals(orderedNumbers(result))) return false;
        for (Pattern unit : UNITS) {
            if (unit.matcher(source).find() && !unit.matcher(result).find()) return false;
        }
        return true;
    }

    private static List<String> numbers(String text) {
        List<String> result = orderedNumbers(text);
        Collections.sort(result);
        return result;
    }

    private static List<String> orderedNumbers(String text) {
        var matcher = NUMBERS.matcher(Normalizer.normalize(text, Normalizer.Form.NFKC));
        List<String> result = new ArrayList<>();
        while (matcher.find()) {
            String value = matcher.group();
            result.add(GROUPED.matcher(value).matches() ? value.replaceAll("[^0-9]", "")
                    : value.replace(',', '.'));
        }
        return result;
    }
}
