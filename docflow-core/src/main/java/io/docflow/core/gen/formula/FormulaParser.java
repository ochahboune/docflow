package io.docflow.core.gen.formula;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

public final class FormulaParser {

    private final String src;
    private int pos;

    private FormulaParser(String src) {
        this.src = src;
        this.pos = 0;
    }

    public static FormulaNode parse(String expr) {
        FormulaParser p = new FormulaParser(expr.trim());
        FormulaNode node = p.expr();
        p.skipWs();
        if (p.pos < p.src.length()) {
            throw new IllegalArgumentException(
                "Formule invalide, caractère inattendu à la position " + p.pos + " : " + expr);
        }
        return node;
    }

    private FormulaNode expr() { return additive(); }

    private FormulaNode additive() {
        FormulaNode left = multiplicative();
        skipWs();
        while (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) {
            char op = src.charAt(pos++);
            FormulaNode right = multiplicative();
            left = new FormulaNode.BinaryOp(left, op, right);
            skipWs();
        }
        return left;
    }

    private FormulaNode multiplicative() {
        FormulaNode left = unary();
        skipWs();
        while (pos < src.length() && (src.charAt(pos) == '*' || src.charAt(pos) == '/')) {
            char op = src.charAt(pos++);
            FormulaNode right = unary();
            left = new FormulaNode.BinaryOp(left, op, right);
            skipWs();
        }
        return left;
    }

    private FormulaNode unary() {
        skipWs();
        if (pos < src.length() && src.charAt(pos) == '-') {
            pos++;
            return new FormulaNode.Negate(primary());
        }
        return primary();
    }

    private FormulaNode primary() {
        skipWs();
        if (pos >= src.length())
            throw new IllegalArgumentException("Fin de formule inattendue");

        char c = src.charAt(pos);

        if (c == '(') {
            pos++;
            FormulaNode node = expr();
            skipWs();
            expect(')');
            return node;
        }

        if (c == '"') {
            return parseString();
        }

        if (Character.isDigit(c) || c == '.') {
            return parseNumber();
        }

        if (Character.isLetter(c) || c == '_') {
            return parseIdentOrCall();
        }

        throw new IllegalArgumentException(
            "Caractère inattendu à la position " + pos + " : '" + c + "'");
    }

    private FormulaNode parseString() {
        pos++; // skip opening "
        StringBuilder sb = new StringBuilder();
        while (pos < src.length() && src.charAt(pos) != '"') {
            sb.append(src.charAt(pos++));
        }
        expect('"');
        return new FormulaNode.Literal(sb.toString());
    }

    private FormulaNode parseNumber() {
        int start = pos;
        while (pos < src.length() && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) {
            pos++;
        }
        return new FormulaNode.Literal(new BigDecimal(src.substring(start, pos)));
    }

    private FormulaNode parseIdentOrCall() {
        String ident = readIdent();
        skipWs();

        if (pos < src.length() && src.charAt(pos) == '(') {
            // function call
            pos++;
            List<FormulaNode> args = new ArrayList<>();
            skipWs();
            if (pos < src.length() && src.charAt(pos) != ')') {
                args.add(expr());
                skipWs();
                while (pos < src.length() && src.charAt(pos) == ',') {
                    pos++;
                    args.add(expr());
                    skipWs();
                }
            }
            expect(')');
            return new FormulaNode.FunctionCall(ident, args);
        }

        if (pos < src.length() && src.charAt(pos) == '.') {
            pos++;
            String field = readIdent();
            return new FormulaNode.CollectionFieldRef(ident, field);
        }

        return new FormulaNode.FieldRef(ident);
    }

    private String readIdent() {
        skipWs();
        int start = pos;
        while (pos < src.length() &&
               (Character.isLetterOrDigit(src.charAt(pos)) || src.charAt(pos) == '_')) {
            pos++;
        }
        if (start == pos)
            throw new IllegalArgumentException("Identifiant attendu à la position " + pos);
        return src.substring(start, pos);
    }

    private void skipWs() {
        while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
    }

    private void expect(char ch) {
        skipWs();
        if (pos >= src.length() || src.charAt(pos) != ch) {
            throw new IllegalArgumentException(
                "'" + ch + "' attendu à la position " + pos);
        }
        pos++;
    }
}
