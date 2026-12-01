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
    private static final Pattern BOX_PRICE = Pattern.compile("(?iuU)(короб(?:ок|ки|ку))" + PRICE);
    private static final Pattern CRATE_PRICE = Pattern.compile("(?iuU)(ящик(?:ов|а)?)" + PRICE);
    private static final Pattern[] UNITS = {
            Pattern.compile("(?iuU)₸|тенге|теңге|\\b(?:tenge|kzt)\\b|坚戈"),
            Pattern.compile("(?iuU)₽|рубл[яьеё]|рубль|\\b(?:rubles?|roubles?|rub)\\b|卢布"),
            Pattern.compile("(?iuU)\\$|доллар|\\b(?:dollars?|usd)\\b|美元"),
            Pattern.compile("(?iuU)юан[ьяей]|\\b(?:yuan|cny)\\b|人民币|[0-9]\\s*元"),
            Pattern.compile("(?iuU)\\b(?:кг|kg|kilos?|kilograms?|килограмм[а-я]*)\\b|公斤|千克"),
            Pattern.compile("(?iuU)\\b(?:см|cm|centimet[er]{2}s?|сантиметр[а-я]*)\\b|厘米"),
            Pattern.compile("(?iuU)м²|m²|квадратн[а-я]+ метр|square met(?:er|re)|平方米")
    };

    private TradeText() {}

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
        for (Pattern unit : UNITS) {
            if (unit.matcher(source).find() && !unit.matcher(result).find()) return false;
        }
        return true;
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
