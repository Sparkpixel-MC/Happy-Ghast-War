package top.sparkpixel.hgw.game.rule;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * A cost consisting of a set of materials (written in the rules as {@code 8E + 2D}). Immutable.
 * <p>
 * Parsing rules: multiple entries are separated by {@code +} (commas, full-width plus signs, and whitespace are also accepted); each entry is "amount + currency code",
 * and an omitted amount is treated as 1. An unknown code, a non-integer, or a non-positive number throws {@link IllegalArgumentException}.
 */
public final class Cost {

    private static final Cost EMPTY = new Cost(Map.of());

    private final Map<Currency, Integer> amounts;

    private Cost(Map<Currency, Integer> amounts) {
        // Preserve insertion order: "1NA + 3D + 5E" from the rules table is displayed as written
        Map<Currency, Integer> copy = new LinkedHashMap<>();
        amounts.forEach((currency, amount) -> {
            if (amount != null && amount > 0) {
                copy.put(currency, amount);
            }
        });
        this.amounts = Collections.unmodifiableMap(copy);
    }

    public static Cost empty() {
        return EMPTY;
    }

    /** Constructs from "currency, amount, currency, amount …" pairs */
    public static Cost of(Object... pairs) {
        if (pairs.length % 2 != 0) {
            throw new IllegalArgumentException("Cost.of expects currency/amount pairs");
        }
        Map<Currency, Integer> map = new LinkedHashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            if (!(pairs[i] instanceof Currency currency)) {
                throw new IllegalArgumentException("Not a currency: " + pairs[i]);
            }
            if (!(pairs[i + 1] instanceof Integer amount)) {
                throw new IllegalArgumentException("Not an amount: " + pairs[i + 1]);
            }
            map.merge(currency, amount, Integer::sum);
        }
        return new Cost(map);
    }

    public static Cost of(Map<Currency, Integer> amounts) {
        if (amounts == null || amounts.isEmpty()) {
            return EMPTY;
        }
        return new Cost(amounts);
    }

    /** Parses a price in the form {@code 8E+2D}; a blank string is treated as zero cost */
    public static Cost parse(String expression) {
        if (expression == null || expression.isBlank()) {
            return EMPTY;
        }
        String normalized = expression.replace('，', '+').replace(',', '+').replace('＋', '+');
        Map<Currency, Integer> map = new LinkedHashMap<>();
        for (String token : normalized.split("\\+")) {
            String part = token.trim();
            if (part.isEmpty()) {
                // Repeated replacement of "+ " in the expression can leave empty segments; simply ignore them
                continue;
            }
            // The trailing letters of an entry are the currency code; the leading part is the amount
            int split = part.length();
            while (split > 0 && Character.isLetter(part.charAt(split - 1))) {
                split--;
            }
            String number = part.substring(0, split).trim();
            String code = part.substring(split).trim();
            Currency currency = Currency.byCode(code);
            if (currency == null) {
                throw new IllegalArgumentException("Unknown currency code in cost: " + expression);
            }
            int amount;
            try {
                amount = number.isEmpty() ? 1 : Integer.parseInt(number);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid amount in cost: " + expression, e);
            }
            if (amount <= 0) {
                throw new IllegalArgumentException("Amount must be positive in cost: " + expression);
            }
            map.merge(currency, amount, Integer::sum);
        }
        return new Cost(map);
    }

    /** Cost amount for a currency, or 0 if not included */
    public int get(Currency currency) {
        return amounts.getOrDefault(currency, 0);
    }

    public boolean isEmpty() {
        return amounts.isEmpty();
    }

    /** Read-only view (preserving insertion order) */
    public Map<Currency, Integer> asMap() {
        return amounts;
    }

    /** All entries (preserving insertion order) */
    public List<Map.Entry<Currency, Integer>> entries() {
        return List.copyOf(amounts.entrySet());
    }

    public Cost plus(Cost other) {
        if (other == null || other.isEmpty()) {
            return this;
        }
        if (this.isEmpty()) {
            return other;
        }
        Map<Currency, Integer> sum = new LinkedHashMap<>();
        sum.putAll(this.amounts);
        other.amounts.forEach((currency, amount) -> sum.merge(currency, amount, Integer::sum));
        return new Cost(sum);
    }

    /** Removes a currency (used as the first half of substitutions such as "replace 1NA with 2HC+2D") */
    public Cost without(Currency currency) {
        if (!amounts.containsKey(currency)) {
            return this;
        }
        Map<Currency, Integer> copy = new LinkedHashMap<>();
        copy.putAll(amounts);
        copy.remove(currency);
        return new Cost(copy);
    }

    /** Replaces one currency with another set of materials, scaled by the amount of {@code from} */
    public Cost substitute(Currency from, Cost replacement) {
        int count = get(from);
        if (count == 0) {
            return this;
        }
        if (replacement == null || replacement.isEmpty()) {
            return without(from);
        }
        Map<Currency, Integer> scaled = new LinkedHashMap<>();
        for (Map.Entry<Currency, Integer> entry : replacement.entries()) {
            scaled.put(entry.getKey(), entry.getValue() * count);
        }
        return without(from).plus(new Cost(scaled));
    }

    /** Whether the player's available amounts cover the entire cost */
    public boolean isAffordable(Function<Currency, Integer> available) {
        for (Map.Entry<Currency, Integer> entry : amounts.entrySet()) {
            Integer have = available.apply(entry.getKey());
            if (have == null || have < entry.getValue()) {
                return false;
            }
        }
        return true;
    }

    /** Shortfall: lists only the currencies that are insufficient and their deficits */
    public Map<Currency, Integer> missing(Function<Currency, Integer> available) {
        Map<Currency, Integer> missing = new LinkedHashMap<>();
        for (Map.Entry<Currency, Integer> entry : amounts.entrySet()) {
            Integer have = available.apply(entry.getKey());
            int lack = entry.getValue() - (have == null ? 0 : have);
            if (lack > 0) {
                missing.put(entry.getKey(), lack);
            }
        }
        return missing;
    }

    /** Rule notation: {@code 8E+2D} */
    public String format() {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<Currency, Integer> entry : entries()) {
            if (!builder.isEmpty()) {
                builder.append('+');
            }
            builder.append(entry.getValue()).append(entry.getKey().code());
        }
        return builder.toString();
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Cost cost)) {
            return false;
        }
        return amounts.equals(cost.amounts);
    }

    @Override
    public int hashCode() {
        return amounts.hashCode();
    }

    @Override
    public String toString() {
        return isEmpty() ? "-" : format();
    }
}
