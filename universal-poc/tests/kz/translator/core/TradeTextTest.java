package kz.translator.core;

public final class TradeTextTest {
    public static void main(String[] args) {
        String source = "Мне нужно 35 коробок по 4200 тенге.";
        String expanded = TradeText.expandRussianUnitPrice("ru", source);
        if (!expanded.contains("Цена за одну коробку") || !TradeText.preservesDigits(source, expanded)) {
            throw new AssertionError(expanded);
        }
        if (!TradeText.preservesDigits(source, "价格为4,200坚戈，需要35箱")) throw new AssertionError("grouped");
        if (TradeText.preservesDigits(source, "价格为420坚戈，需要35箱")) throw new AssertionError("wrong price");
        if (TradeText.preservesDigits(source, "价格为4200坚戈")) throw new AssertionError("missing quantity");
        if (TradeText.preservesDigits("Цена 2,5 доллара", "Price 25 dollars")) throw new AssertionError("decimal");
        if (!TradeText.preservesDigits("Цена 2,5 доллара", "Price 2.5 dollars")) throw new AssertionError("decimal");
        if (TradeText.preservesDigits("Я куплю.", "")) throw new AssertionError("empty result");
        System.out.println("PASS: 7 trade translation checks");
    }
}
