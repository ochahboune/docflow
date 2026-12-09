package io.docflow.core.gen.formula;

import io.docflow.core.gen.calendar.MoroccanCalendar;
import io.docflow.core.gen.words.WordsFr;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class FormulaEvaluator {

    private static final MoroccanCalendar CALENDAR = new MoroccanCalendar();

    public static Object eval(
        FormulaNode node,
        Map<String, Object> scalars,
        Map<String, List<Map<String, Object>>> collections
    ) {
        return evalInRow(node, Map.of(), scalars, collections);
    }

    public static Object evalInRow(
        FormulaNode node,
        Map<String, Object> rowValues,
        Map<String, Object> scalars,
        Map<String, List<Map<String, Object>>> collections
    ) {
        return switch (node) {
            case FormulaNode.Literal(var v) -> v;

            case FormulaNode.FieldRef(var name) -> {
                Object v = rowValues.get(name);
                if (v == null) v = scalars.get(name);
                yield v;
            }

            case FormulaNode.CollectionFieldRef(var coll, var field) -> {
                // when used outside sum(), return the collection row list (unusual)
                yield collections.getOrDefault(coll, List.of());
            }

            case FormulaNode.Negate(var inner) -> {
                Object v = evalInRow(inner, rowValues, scalars, collections);
                yield toBigDecimal(v).negate();
            }

            case FormulaNode.BinaryOp(var left, var op, var right) -> {
                Object lv = evalInRow(left, rowValues, scalars, collections);
                Object rv = evalInRow(right, rowValues, scalars, collections);
                BigDecimal l = toBigDecimal(lv);
                BigDecimal r = toBigDecimal(rv);
                yield switch (op) {
                    case '+' -> l.add(r);
                    case '-' -> l.subtract(r);
                    case '*' -> l.multiply(r);
                    case '/' -> l.divide(r, 10, RoundingMode.HALF_UP);
                    default -> throw new IllegalArgumentException("Opérateur inconnu : " + op);
                };
            }

            case FormulaNode.FunctionCall(var name, var args) ->
                evalFunction(name, args, rowValues, scalars, collections);
        };
    }

    private static Object evalFunction(
        String name,
        List<FormulaNode> args,
        Map<String, Object> rowValues,
        Map<String, Object> scalars,
        Map<String, List<Map<String, Object>>> collections
    ) {
        return switch (name.toLowerCase()) {
            case "round" -> {
                BigDecimal x = toBigDecimal(evalInRow(args.get(0), rowValues, scalars, collections));
                int scale = toBigDecimal(evalInRow(args.get(1), rowValues, scalars, collections)).intValue();
                yield x.setScale(scale, RoundingMode.HALF_UP);
            }
            case "words_fr" -> {
                BigDecimal x = toBigDecimal(evalInRow(args.get(0), rowValues, scalars, collections));
                yield WordsFr.convert(x);
            }
            case "next_month" -> {
                Object d = evalInRow(args.get(0), rowValues, scalars, collections);
                LocalDate ld = toLocalDate(d);
                yield YearMonth.from(ld).plusMonths(1).atDay(1);
            }
            case "last_working_day" -> {
                Object d = evalInRow(args.get(0), rowValues, scalars, collections);
                YearMonth ym = toYearMonth(d);
                yield CALENDAR.lastWorkingDay(ym);
            }
            case "working_days" -> {
                Object d = evalInRow(args.get(0), rowValues, scalars, collections);
                YearMonth ym = toYearMonth(d);
                yield new BigDecimal(CALENDAR.workingDays(ym));
            }
            case "increment" -> {
                Object id = evalInRow(args.get(0), rowValues, scalars, collections);
                yield increment(id.toString());
            }
            case "format" -> {
                Object d = evalInRow(args.get(0), rowValues, scalars, collections);
                String pattern = evalInRow(args.get(1), rowValues, scalars, collections).toString();
                String lang = args.size() > 2
                    ? evalInRow(args.get(2), rowValues, scalars, collections).toString()
                    : "fr";
                LocalDate ld = toLocalDate(d);
                yield ld.format(DateTimeFormatter.ofPattern(pattern, Locale.forLanguageTag(lang)));
            }
            case "sum" -> {
                // arg must be CollectionFieldRef
                FormulaNode arg = args.get(0);
                if (!(arg instanceof FormulaNode.CollectionFieldRef cref)) {
                    throw new IllegalArgumentException("sum() attend une référence collection.champ");
                }
                List<Map<String, Object>> rows = collections.getOrDefault(cref.collection(), List.of());
                BigDecimal total = BigDecimal.ZERO.setScale(2, RoundingMode.HALF_UP);
                for (Map<String, Object> row : rows) {
                    Object v = row.get(cref.field());
                    if (v != null) total = total.add(toBigDecimal(v));
                }
                yield total;
            }
            case "count" -> {
                FormulaNode arg = args.get(0);
                String collName = switch (arg) {
                    case FormulaNode.FieldRef(var n) -> n;
                    case FormulaNode.CollectionFieldRef(var c, var f) -> c;
                    default -> throw new IllegalArgumentException("count() attend un nom de collection");
                };
                yield new BigDecimal(collections.getOrDefault(collName, List.of()).size());
            }
            default -> throw new IllegalArgumentException("Fonction inconnue : " + name);
        };
    }

    public static BigDecimal toBigDecimal(Object v) {
        if (v == null) throw new IllegalArgumentException("Valeur nulle inattendue dans une formule");
        if (v instanceof BigDecimal bd) return bd;
        if (v instanceof Integer i) return BigDecimal.valueOf(i);
        if (v instanceof Long l) return BigDecimal.valueOf(l);
        if (v instanceof Double d) return BigDecimal.valueOf(d);
        if (v instanceof Number n) return BigDecimal.valueOf(n.doubleValue());
        try { return new BigDecimal(v.toString()); }
        catch (NumberFormatException e) {
            throw new IllegalArgumentException("Impossible de convertir en nombre : " + v);
        }
    }

    private static LocalDate toLocalDate(Object v) {
        if (v instanceof LocalDate ld) return ld;
        String s = v.toString();
        // Try ISO first
        try { return LocalDate.parse(s); } catch (Exception ignored) {}
        // Try dd/MM/yyyy
        try { return LocalDate.parse(s, DateTimeFormatter.ofPattern("dd/MM/yyyy")); } catch (Exception ignored) {}
        throw new IllegalArgumentException("Impossible d'interpréter la date : " + v);
    }

    private static YearMonth toYearMonth(Object v) {
        if (v instanceof YearMonth ym) return ym;
        if (v instanceof LocalDate ld) return YearMonth.from(ld);
        String s = v.toString();
        // Try yyyy-MM
        try { return YearMonth.parse(s); } catch (Exception ignored) {}
        // Try as a full date, extract YearMonth
        try { return YearMonth.from(LocalDate.parse(s)); } catch (Exception ignored) {}
        throw new IllegalArgumentException("Impossible d'interpréter le mois : " + v);
    }

    private static final Pattern LAST_NUMBER = Pattern.compile("(\\d+)(?!.*\\d)", Pattern.DOTALL);

    static String increment(String id) {
        Matcher m = LAST_NUMBER.matcher(id);
        if (!m.find()) throw new IllegalArgumentException("Aucun numéro trouvé dans : " + id);
        String numStr = m.group(1);
        int num = Integer.parseInt(numStr);
        String incremented = String.format("%0" + numStr.length() + "d", num + 1);
        return id.substring(0, m.start(1)) + incremented + id.substring(m.end(1));
    }
}
