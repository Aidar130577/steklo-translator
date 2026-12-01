package kz.translator.core;

public final class TradeTextTest {
    public static void main(String[] args) {
        String source = "Мне нужно 35 коробок по 4200 тенге.";
        String expanded = TradeText.prepare("ru", source);
        if (!expanded.contains("Цена за одну коробку") || !TradeText.preservesDigits(source, expanded)) {
            throw new AssertionError(expanded);
        }
        if (!TradeText.preservesDigits(source, "价格为4,200坚戈，需要35箱")) throw new AssertionError("grouped");
        if (TradeText.preservesDigits(source, "价格为420坚戈，需要35箱")) throw new AssertionError("wrong price");
        if (TradeText.preservesDigits(source, "价格为4200坚戈")) throw new AssertionError("missing quantity");
        if (TradeText.preservesDigits("Цена 2,5 доллара", "Price 25 dollars")) throw new AssertionError("decimal");
        if (!TradeText.preservesDigits("Цена 2,5 доллара", "Price 2.5 dollars")) throw new AssertionError("decimal");
        if (TradeText.preservesDigits("Я куплю.", "")) throw new AssertionError("empty result");
        if (!TradeText.preservesTradeValues("35 коробок по 4200 тенге", "35箱，每箱4200坚戈")) throw new AssertionError("tenge");
        if (TradeText.preservesTradeValues("5 кг", "5 pounds")) throw new AssertionError("changed weight unit");
        if (TradeText.preservesTradeValues("20 долларов", "20 yuan")) throw new AssertionError("changed currency");
        if (!TradeText.prepare("ru", "10 ящиков по 200 тенге").contains("за один ящик")) throw new AssertionError("crate");
        if (!TradeText.preservesTradeValues("5 кг", "5 kilos")) throw new AssertionError("kilo alias");
        if (!TradeText.prepare("zh", "不要买这个。").equals("不要购买这件商品。")) throw new AssertionError("literal shopping phrase");
        if (TradeText.preservesTradeValues("10 коробок по 500 тенге", "500 boxes at 10 tenge")) throw new AssertionError("swapped values");
        if (TradeText.preservesTradeValues("500 тенге", "500 tenge USD")) throw new AssertionError("invented currency");
        if (TradeText.preservesTradeValues("10 коробок", "10 kg boxes")) throw new AssertionError("invented weight");
        if (!TradeText.preservesTradeValues("10 коробок по 500 тенге", "10 boxes at 500 tenge")) throw new AssertionError("valid ordered values");
        System.out.println("PASS: 17 trade translation checks");
    }
}
