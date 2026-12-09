package io.docflow.core.gen.formula;

import java.util.List;

public sealed interface FormulaNode
    permits FormulaNode.Literal, FormulaNode.FieldRef, FormulaNode.CollectionFieldRef,
            FormulaNode.BinaryOp, FormulaNode.FunctionCall, FormulaNode.Negate {

    record Literal(Object value) implements FormulaNode {}
    record FieldRef(String name) implements FormulaNode {}
    record CollectionFieldRef(String collection, String field) implements FormulaNode {}
    record BinaryOp(FormulaNode left, char op, FormulaNode right) implements FormulaNode {}
    record FunctionCall(String name, List<FormulaNode> args) implements FormulaNode {}
    record Negate(FormulaNode expr) implements FormulaNode {}
}
