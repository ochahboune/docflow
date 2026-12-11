package io.docflow.mapping.welinkcrafacture;

import io.docflow.api.CheckResult;
import io.docflow.api.Inputs;
import io.docflow.api.Mapping;
import io.docflow.api.doc.SourceDocument;
import io.docflow.api.fx.WordsFr;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Welink / Aryamind — PV de réception → Facture.
 * Target type {@link WelinkCraFactureTarget} is GENERATED from
 * {@code templates/welink-cra-facture.docx} + {@code out/B_exemple.docx}
 * by docflow-codegen-maven-plugin. Only this file is written by hand.
 */
public final class WelinkCraFactureMapping implements Mapping<SourceDto, WelinkCraFactureTarget> {

    private static final Locale FR_MA = Locale.forLanguageTag("fr-MA");
    private static final DateTimeFormatter DMY = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final BigDecimal DEFAULT_TAUX = new BigDecimal("2500");

    @Override public String id()       { return "welink-cra-facture"; }
    @Override public String name()     { return "Welink CRA → Facture"; }
    @Override public String template() { return "templates/welink-cra-facture.docx"; }

    @Override
    public SourceDto read(SourceDocument a) {
        String consultant  = cleanConsultant(a.valueAfter("Nom du consultant").orElse(""));
        String clientShort = a.valueAfter("Client").orElse("").trim();
        String clientFinal = expandClient(clientShort);
        String techno      = a.valueAfter("Mission").orElse("").replaceFirst("^(?i)Consultant\\s+", "").trim();
        String periode     = toLongMonth(firstMoisLine(a));
        int jours          = daysFromGrid(a);
        return new SourceDto(consultant, clientFinal, techno, periode, jours);
    }

    @Override
    public Map<String, String> fieldErrors(SourceDocument a) {
        Map<String, String> errs = new LinkedHashMap<>();
        if (a.valueAfter("Nom du consultant").map(String::trim).filter(s -> !s.isEmpty()).isEmpty())
            errs.put("consultant", "Nom du consultant : introuvable dans le document A");
        if (a.valueAfter("Client").map(String::trim).filter(s -> !s.isEmpty()).isEmpty())
            errs.put("client_final", "Client : introuvable dans le document A");
        if (firstMoisLine(a).isBlank())
            errs.put("periode", "Mois : introuvable dans le document A");
        if (daysFromGrid(a) == 0)
            errs.put("jours", "Nombre de jours : grille introuvable dans le document A");
        return errs;
    }

    /** Every tag in the template MUST be set here. A missing field is caught
     *  at compile time: the generated record's canonical constructor forces it. */
    @Override
    public WelinkCraFactureTarget map(SourceDto s, Inputs in) {
        String consultant  = override(in.get("consultant"),   s.consultant());
        String clientFinal = override(in.get("client_final"), s.client_final());
        String techno      = override(in.get("techno"),       s.techno());
        String periode     = override(in.get("periode"),      s.periode());
        int joursInt       = overrideInt(in.get("jours"),     s.jours());
        String bdc         = override(in.get("bdc"),          "");

        BigDecimal taux    = parseAmountOr(in.get("taux"),     DEFAULT_TAUX);
        BigDecimal tauxTva = parseAmountOr(in.get("taux_tva"), new BigDecimal("20"));

        LocalDate dateFacture = parseDate(in.get("date_facture"));
        if (dateFacture == null) dateFacture = lastDayOfMonth(periode);
        if (dateFacture == null) dateFacture = LocalDate.now();
        LocalDate dateEcheance = dateFacture.plusDays(60);

        BigDecimal joursBd = BigDecimal.valueOf(joursInt);
        BigDecimal ht  = round2(taux.multiply(joursBd));
        BigDecimal tva = round2(ht.multiply(tauxTva).divide(new BigDecimal("100"), 10, RoundingMode.HALF_UP));
        BigDecimal ttc = round2(ht.add(tva));

        return new WelinkCraFactureTarget(
            in.getOrDefault("numero_facture", ""),
            dateFacture.format(DMY),
            dateEcheance.format(DMY),
            WordsFr.convert(ttc).replaceFirst(" et zéro centimes$", ""),
            formatFr(ttc)  + " DH",
            bdc,
            techno,
            consultant,
            clientFinal,
            periode,
            formatJours(joursInt),
            formatUs(taux) + " DH",
            formatUs(ht)   + " DH",
            tauxTva,
            formatUs(tva)  + " DH",
            formatUs(ttc)  + " DH"
        );
    }

    @Override
    public List<CheckResult> checks(WelinkCraFactureTarget t) {
        BigDecimal ht  = parseAmountOr(t.montant_ht(),  null);
        BigDecimal tva = parseAmountOr(t.montant_tva(), null);
        BigDecimal ttc = parseAmountOr(t.montant_ttc(), null);
        int joursInt   = parseJours(t.jours());
        return List.of(
            ht != null && tva != null && ttc != null
                && ht.add(tva).compareTo(ttc) == 0
                ? CheckResult.pass("Total cohérent")
                : CheckResult.fail("Total cohérent", "HT + TVA doit égaler TTC"),
            joursInt >= 1 && joursInt <= 23
                ? CheckResult.pass("Jours valides")
                : CheckResult.fail("Jours valides", "Nombre de jours hors de l'intervalle [1, 23]"),
            isAllowedTva(t.taux_tva())
                ? CheckResult.pass("TVA autorisée")
                : CheckResult.fail("TVA autorisée", "Taux de TVA non autorisé"),
            t.consultant() != null && !t.consultant().isBlank()
                ? CheckResult.pass("Consultant renseigné")
                : CheckResult.fail("Consultant renseigné", "Consultant manquant"),
            t.bdc() != null && !t.bdc().isBlank()
                ? CheckResult.pass("BDC renseigné")
                : CheckResult.fail("BDC renseigné", "Référence BDC manquante")
        );
    }

    // ── helpers ───────────────────────────────────────────────────────────────

    private static String override(String userInput, String fallback) {
        return userInput != null && !userInput.isBlank() ? userInput.trim() : (fallback == null ? "" : fallback);
    }

    private static int overrideInt(String userInput, int fallback) {
        if (userInput != null && !userInput.isBlank()) {
            try { return Integer.parseInt(userInput.trim()); } catch (NumberFormatException ignored) {}
            BigDecimal bd = parseAmount(userInput);
            if (bd != null) return bd.intValueExact();
        }
        return fallback;
    }

    private static BigDecimal parseAmountOr(String s, BigDecimal fallback) {
        BigDecimal bd = parseAmount(s);
        return bd != null ? bd : fallback;
    }

    private static BigDecimal parseAmount(String s) {
        if (s == null || s.isBlank()) return null;
        String cleaned = s.trim().replace("DH", "").replace(" ", "").replace(" ", "").trim();
        if (cleaned.contains(",") && cleaned.contains(".")) cleaned = cleaned.replace(",", "");
        else if (cleaned.contains(","))                     cleaned = cleaned.replace(",", ".");
        try { return new BigDecimal(cleaned); } catch (NumberFormatException e) { return null; }
    }

    private static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) return null;
        try { return LocalDate.parse(s.trim(), DMY); } catch (Exception e) { return null; }
    }

    /** "Octobre 2026" / "Novembre 2026" → last day of that month (31/10/2026,
     *  30/11/2026, …). Returns null when the periode can't be parsed. */
    private static LocalDate lastDayOfMonth(String periode) {
        if (periode == null || periode.isBlank()) return null;
        String[] parts = periode.trim().split("\\s+");
        if (parts.length != 2) return null;
        int month = switch (parts[0].toLowerCase(Locale.ROOT)) {
            case "janvier"   -> 1;
            case "février", "fevrier" -> 2;
            case "mars"      -> 3;
            case "avril"     -> 4;
            case "mai"       -> 5;
            case "juin"      -> 6;
            case "juillet"   -> 7;
            case "août", "aout" -> 8;
            case "septembre" -> 9;
            case "octobre"   -> 10;
            case "novembre"  -> 11;
            case "décembre", "decembre" -> 12;
            default          -> -1;
        };
        if (month < 1) return null;
        int year;
        try { year = Integer.parseInt(parts[1]); } catch (NumberFormatException e) { return null; }
        return LocalDate.of(year, month, 1).withDayOfMonth(
            LocalDate.of(year, month, 1).lengthOfMonth());
    }

    private static BigDecimal round2(BigDecimal v) {
        return v == null ? null : v.setScale(2, RoundingMode.HALF_UP);
    }

    private static String formatUs(BigDecimal bd) {
        if (bd == null) return "";
        java.text.DecimalFormatSymbols sy = new java.text.DecimalFormatSymbols(Locale.US);
        return new java.text.DecimalFormat("#,##0.00", sy).format(bd);
    }

    private static String formatFr(BigDecimal bd) {
        if (bd == null) return "";
        java.text.DecimalFormatSymbols sy = new java.text.DecimalFormatSymbols(Locale.US);
        sy.setGroupingSeparator(' ');
        sy.setDecimalSeparator(',');
        return new java.text.DecimalFormat("#,##0.00", sy).format(bd);
    }

    /** "17" → "17.0" (period decimal, one digit, matching B's cell). */
    private static String formatJours(int n) {
        return n + ".0";
    }

    private static int parseJours(String formatted) {
        if (formatted == null || formatted.isBlank()) return 0;
        try { return (int) Math.round(Double.parseDouble(formatted.trim())); }
        catch (NumberFormatException e) { return 0; }
    }

    private static boolean isAllowedTva(BigDecimal taux) {
        if (taux == null) return false;
        for (String v : new String[]{"0", "7", "10", "14", "20"})
            if (new BigDecimal(v).compareTo(taux) == 0) return true;
        return false;
    }

    /** "OTHMAN CHAHBOUNE (CGI)" → "Othmane Chahboune" (title-case; first name
     *  normalised to "Othmane"; trailing (CGI) stripped). */
    private static String cleanConsultant(String raw) {
        String s = raw.replaceAll("\\([^)]*\\)", "").trim();
        if (s.isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        for (String w : s.split("\\s+")) {
            if (w.isEmpty()) continue;
            String lower = w.toLowerCase(Locale.ROOT);
            out.append(Character.toUpperCase(lower.charAt(0))).append(lower.substring(1)).append(' ');
        }
        return out.toString().trim().replaceFirst("^Othman\\b", "Othmane");
    }

    /** "CGI" → "CGI Technologies et Solutions Maroc". Any other short code
     *  passes through unchanged; the operator can override via the UI. */
    private static String expandClient(String shortName) {
        String s = shortName.trim();
        if (s.equalsIgnoreCase("CGI")) return "CGI Technologies et Solutions Maroc";
        return s;
    }

    private static String firstMoisLine(SourceDocument a) {
        for (String ln : a.allLines()) {
            String t = ln.trim();
            if (t.matches("(?i)(jan|f[ée]v|mars|avr|mai|juin|juil|ao[uû]t|sept|oct|nov|d[ée]c)[a-zéû]*\\s+\\d{4}"))
                return t;
        }
        return a.valueAfter("Mois").orElse("").trim();
    }

    /** "Nov 2026" → "Novembre 2026". Already-full names pass through. */
    private static String toLongMonth(String s) {
        if (s == null || s.isBlank()) return "";
        String t = s.trim().replaceAll("\\.", "");
        String[] parts = t.split("\\s+");
        if (parts.length != 2) return t;
        String month = parts[0].toLowerCase(Locale.ROOT);
        String year  = parts[1];
        String full = switch (month) {
            case "jan", "janv", "janvier"                   -> "Janvier";
            case "fev", "fév", "févr", "février", "fevrier" -> "Février";
            case "mar", "mars"                              -> "Mars";
            case "avr", "avril"                             -> "Avril";
            case "mai"                                      -> "Mai";
            case "jun", "juin"                              -> "Juin";
            case "jul", "juil", "juillet"                   -> "Juillet";
            case "aou", "août", "aout"                      -> "Août";
            case "sep", "sept", "septembre"                 -> "Septembre";
            case "oct", "octobre"                           -> "Octobre";
            case "nov", "novembre"                          -> "Novembre";
            case "dec", "déc", "décembre", "decembre"       -> "Décembre";
            default                                          -> parts[0];
        };
        return full + " " + year;
    }

    /** Count the "1" cells in the weekly grid of A. Falls back to "NN JH" if
     *  the grid cannot be parsed (OCR slop). */
    private static int daysFromGrid(SourceDocument a) {
        int total = 0;
        for (String ln : a.allLines()) {
            String t = ln.trim();
            if (!t.matches("^\\d{1,2}\\s*[A-Za-zéû]+\\s*\\d{4}\\s*/\\s*\\d{1,2}\\s*[A-Za-zéû]+\\s*\\d{4}.*")) continue;
            String rest = t.replaceFirst("^\\d{1,2}\\s*[A-Za-zéû]+\\s*\\d{4}\\s*/\\s*\\d{1,2}\\s*[A-Za-zéû]+\\s*\\d{4}\\s*", "");
            for (String tok : rest.split("\\s+")) {
                if (tok.equals("1")) total++;
            }
        }
        if (total == 0) {
            for (String ln : a.allLines()) {
                var m = java.util.regex.Pattern.compile("(\\d{1,3})\\s*JH").matcher(ln);
                if (m.find()) {
                    try { total = Integer.parseInt(m.group(1)); break; }
                    catch (NumberFormatException ignored) {}
                }
            }
        }
        return total;
    }
}
