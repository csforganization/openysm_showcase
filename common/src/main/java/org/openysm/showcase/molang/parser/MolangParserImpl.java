package org.openysm.showcase.molang.parser;

import org.openysm.showcase.molang.lexer.MolangLexer;
import org.openysm.showcase.molang.lexer.Token;
import org.openysm.showcase.molang.lexer.TokenKind;
import org.openysm.showcase.molang.parser.ast.*;
import org.openysm.showcase.molang.runtime.Function;
import org.openysm.showcase.molang.runtime.binding.ObjectBinding;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import static java.util.Objects.requireNonNull;

public final class MolangParserImpl implements MolangParser {

    private static final int PRECEDENCE_QUES = 1400;   // 三元条件运算符优先级的值必须与其他运算符不同
    private static final Object UNSET_FLAG = new Object();

    private final MolangLexer lexer;
    private final ObjectBinding binding;
    private final boolean published;
    private int consumptions;
    private int depth;

    private static final int MAX_CONSUMPTIONS = 65_536;
    private static final int MAX_DEPTH = 48;

    // the last parsed expression, returned by next()
    // we have to use Object and a flag since null is a valid value too
    private @Nullable Object current = UNSET_FLAG;

    MolangParserImpl(final @NotNull MolangLexer lexer, @NotNull ObjectBinding binding) {
        this(lexer, binding, false);
    }

    MolangParserImpl(MolangLexer lexer, ObjectBinding binding, boolean published) {
        this.published = published;
        this.lexer = requireNonNull(lexer, "lexer");
        this.binding = requireNonNull(binding, "binding");
    }

    private Token consume(MolangLexer lexer) throws IOException {
        Token token = lexer.next();
        if (this.published && token.kind() != TokenKind.EOF && ++this.consumptions > MAX_CONSUMPTIONS) {
            throw new ParseException("Published MoLang token limit exceeded", lexer.cursor());
        }
        return token;
    }

    //
    // Parses a single expression.
    // Single expressions don't require a left-hand expression
    // to be parsed, e.g. literals, statements, identifiers,
    // wrapped expressions and execution scopes
    //
    @NotNull
    Expression parseSingle(final @NotNull MolangLexer lexer) throws IOException {
        Token token = lexer.current();
        switch (token.kind()) {
            case FLOAT:
                consume(lexer);
                return new FloatExpression(Float.parseFloat(token.value()));
            case STRING:
                consume(lexer);
                return new StringExpression(token.value());
            case TRUE:
                consume(lexer);
                return FloatExpression.ONE;
            case FALSE:
                consume(lexer);
                return FloatExpression.ZERO;
            case LPAREN:
                consume(lexer);
                // wrapped expression: (expression)
                Expression expression = parseCompoundExpression(lexer, 0);
                token = lexer.current();
                if (token.kind() != TokenKind.RPAREN) {
                    throw new ParseException("Non closed expression", lexer.cursor());
                }
                consume(lexer);
                return expression;
            case LBRACE:
                consume(lexer);
                token = lexer.current();
                List<Expression> expressions = new ArrayList<>();
                while (token.kind() != TokenKind.RBRACE) {
                    expressions.add(parseCompoundExpression(lexer, 0));
                    Token current = lexer.current();
                    if (current.kind() == TokenKind.RBRACE) {
                        consume(lexer);
                        return new ExecutionScopeExpression(expressions);
                    }

                    if (current.kind() == TokenKind.EOF) {
                        throw new ParseException("Found the end before the execution scope closing token", lexer.cursor());
                    }
                    if (current.kind() == TokenKind.ERROR) {
                        throw new ParseException("Found an invalid token (error): " + current.value(), lexer.cursor());
                    }
                    if (current.kind() != TokenKind.SEMICOLON) {
                        throw new ParseException("Missing semicolon", lexer.cursor());
                    }
                    token = consume(lexer);
                }
                consume(lexer);
                return new ExecutionScopeExpression(expressions);
            case BREAK:
                consume(lexer);
                return new StatementExpression(StatementExpression.Op.BREAK);
            case CONTINUE:
                consume(lexer);
                return new StatementExpression(StatementExpression.Op.CONTINUE);
            case IDENTIFIER:
                Object lastTarget = binding.getProperty(token.value());
                if (lastTarget == null) {
                    throw new ParseException("Failed to get property: " + token.value(), lexer.cursor());
                }
                Expression expr = IdentifierExpression.get(token.value(), lastTarget);
                token = consume(lexer);
                if (token.kind() == TokenKind.DOT) {
                    token = consume(lexer);

                    if (token.kind() != TokenKind.IDENTIFIER) {
                        throw new ParseException("Unexpected token, expected a valid field token", lexer.cursor());
                    }

                    if (lastTarget instanceof ObjectBinding) {
                        lastTarget = ((ObjectBinding) lastTarget).getProperty(token.value());
                    } else {
                        throw new ParseException("Illegal access to : " + token.value(), lexer.cursor());
                    }
                    if (lastTarget == null) {
                        throw new ParseException("Failed to get property: " + token.value(), lexer.cursor());
                    }

                    expr = IdentifierExpression.get(token.value(), lastTarget);
                    consume(lexer);
                }

                return expr;
            case PLUS:
                consume(lexer);
                return parseCompoundExpression(lexer, UnaryExpression.Op.PLUS.precedence());
            case SUB:
                consume(lexer);
                return new UnaryExpression(UnaryExpression.Op.ARITHMETICAL_NEGATION, parseCompoundExpression(lexer, UnaryExpression.Op.ARITHMETICAL_NEGATION.precedence()));
            case BANG:
                consume(lexer);
                return new UnaryExpression(UnaryExpression.Op.LOGICAL_NEGATION, parseCompoundExpression(lexer, UnaryExpression.Op.LOGICAL_NEGATION.precedence()));
            case RETURN:
                consume(lexer);
                return new UnaryExpression(UnaryExpression.Op.RETURN, parseCompoundExpression(lexer, UnaryExpression.Op.RETURN.precedence()));
        }

        throw new ParseException("Expected an expression.", lexer.cursor());
    }

    @NotNull
    Expression parseCompoundExpression(
            final @NotNull MolangLexer lexer,
            final int lastPrecedence
    ) throws IOException {
        if (!this.published) {
            return parseCompoundExpressionUnchecked(lexer, lastPrecedence);
        }
        if (++this.depth > MAX_DEPTH) {
            throw new ParseException("Published MoLang parser nesting limit exceeded", lexer.cursor());
        }
        try {
            return parseCompoundExpressionUnchecked(lexer, lastPrecedence);
        } finally {
            this.depth--;
        }
    }

    private Expression parseCompoundExpressionUnchecked(MolangLexer lexer, int lastPrecedence) throws IOException {
        Expression expr = parseSingle(lexer);
        while (true) {
            final Expression compoundExpr = parseCompound(lexer, expr, lastPrecedence);

            // current token
            final Token current = lexer.current();
            if (current.kind() == TokenKind.EOF || current.kind() == TokenKind.SEMICOLON) {
                // found eof, stop parsing, return expr
                return compoundExpr;
            } else if (compoundExpr == expr) {
                return expr;
            }

            expr = compoundExpr;
        }
    }

    @NotNull
    Expression parseCompound(
            final @NotNull MolangLexer lexer,
            final @NotNull Expression left,
            final int lastPrecedence
    ) throws IOException {
        Token current = lexer.current();

        // 保留第一个的逻辑，仅优化内部混淆的变量名
        if (left instanceof CallExpression callExpression) {
            if (current.kind() == TokenKind.LPAREN) {
                if (callExpression.arguments() != CallExpression.EMPTY) {
                    throw new ParseException("Multiple '()' after function name", lexer.cursor());
                }
                consume(lexer);
                final List<Expression> arguments = new ArrayList<>();
                current = lexer.current(); // 更新 current 状态

                if (current.kind() != TokenKind.RPAREN) {
                    while (true) {
                        arguments.add(parseCompoundExpression(lexer, 0));
                        current = lexer.current();
                        if (current.kind() == TokenKind.EOF) {
                            throw new ParseException("Found EOF before closing RPAREN", null);
                        } else if (current.kind() == TokenKind.RPAREN) {
                            consume(lexer);
                            break;
                        } else {
                            if (current.kind() != TokenKind.COMMA) {
                                throw new ParseException("Expected a comma", lexer.cursor());
                            }
                            consume(lexer);
                        }
                    }
                } else {
                    consume(lexer);
                }

                if (!callExpression.function().validateArgumentSize(arguments.size())) {
                    throw new ParseException("Illegal function arguments size", lexer.cursor());
                }
                return new CallExpression(callExpression.function(), new Function.ArgumentCollection(arguments));
            }

            if (!callExpression.function().validateArgumentSize(callExpression.arguments().size())) {
                throw new ParseException("Illegal function arguments size", lexer.cursor());
            }
        }

        switch (current.kind()) {
            case RPAREN:
            case EOF:
                return left;

            case LPAREN: {
                if (lastPrecedence >= BinaryExpression.Op.MUL.precedence()) {
                    return left;
                }
                Expression right = parseCompoundExpression(lexer, BinaryExpression.Op.MUL.precedence());
                return new BinaryExpression(BinaryExpression.Op.MUL, left, right);
            }

            case QUES: {
                // 嵌套的三元条件表达式从右往左执行
                if (lastPrecedence > PRECEDENCE_QUES) {
                    return left;
                }

                consume(lexer);
                final Expression trueValue = parseCompoundExpression(lexer, PRECEDENCE_QUES);

                if (lexer.current().kind() == TokenKind.COLON) {
                    // then it's a ternary expression, since there is a ':', indicating the next expression
                    consume(lexer);
                    return new TernaryConditionalExpression(left, trueValue, parseCompoundExpression(lexer, PRECEDENCE_QUES));
                } else {
                    return new BinaryExpression(BinaryExpression.Op.CONDITIONAL, left, trueValue);
                }
            }

            case LBRACKET: {
                consume(lexer);
                final Expression indexExpression = parseCompoundExpression(lexer, 0);
                if (lexer.current().kind() == TokenKind.RBRACKET) {
                    consume(lexer);
                    return new BinaryOperationExpression(left, indexExpression);
                }
                throw new ParseException("Expect a ']' after array index", lexer.cursor());
            }
        }

        if (current.kind() == TokenKind.DOT) {
            current = consume(lexer);
            if (current.kind() == TokenKind.IDENTIFIER) {
                consume(lexer);
                return new StructAccessExpression(left, current.value());
            } else {
                throw new ParseException("Expect a identifier after struct access operator", lexer.cursor());
            }
        }

        // check for binary expressions
        final BinaryExpression.Op op;

        // @formatter:off
        // I wish this was java 17
        switch (current.kind()) {
            case AMPAMP: op = BinaryExpression.Op.AND; break;
            case BARBAR: op = BinaryExpression.Op.OR; break;
            case LT: op = BinaryExpression.Op.LT; break;
            case LTE: op = BinaryExpression.Op.LTE; break;
            case GT: op = BinaryExpression.Op.GT; break;
            case GTE: op = BinaryExpression.Op.GTE; break;
            case PLUS: op = BinaryExpression.Op.ADD; break;
            case SUB: op = BinaryExpression.Op.SUB; break;
            case STAR: op = BinaryExpression.Op.MUL; break;
            case SLASH: op = BinaryExpression.Op.DIV; break;
            case QUESQUES: op = BinaryExpression.Op.NULL_COALESCE; break;
            case EQ: op = BinaryExpression.Op.ASSIGN; break;
            case EQEQ: op = BinaryExpression.Op.EQ; break;
            case BANGEQ: op = BinaryExpression.Op.NEQ; break;
            case ARROW: op = BinaryExpression.Op.ARROW; break;
            default: return left;
        }
        // @formatter:on

        final int precedence = op.precedence();
        if (lastPrecedence >= precedence) {
            return left;
        }

        consume(lexer);
        return new BinaryExpression(op, left, parseCompoundExpression(lexer, precedence));
    }

    @Override
    public @NotNull MolangLexer lexer() {
        return lexer;
    }

    @Override
    public @Nullable Expression current() {
        if (current == UNSET_FLAG) {
            throw new IllegalStateException("No current parsed expression, call next() at least once!");
        }
        return (Expression) current;
    }

    @Override
    public @Nullable Expression next() throws IOException {
        final Expression expr = next0();
        if (this.published && expr != null) {
            checkAstDepth(expr, 1);
        }
        current = expr;
        return expr;
    }

    // Precedence climbing can construct deep left spines without growing the parser stack.
    private void checkAstDepth(Expression expr, int depth) throws ParseException {
        if (depth > MAX_DEPTH) {
            throw new ParseException("Published MoLang expression depth limit exceeded", lexer.cursor());
        }
        int childDepth = depth + 1;
        if (expr instanceof BinaryExpression binary) {
            checkAstDepth(binary.left(), childDepth);
            checkAstDepth(binary.right(), childDepth);
        } else if (expr instanceof BinaryOperationExpression index) {
            checkAstDepth(index.getLeft(), childDepth);
            checkAstDepth(index.getRight(), childDepth);
        } else if (expr instanceof TernaryConditionalExpression conditional) {
            checkAstDepth(conditional.condition(), childDepth);
            checkAstDepth(conditional.trueExpression(), childDepth);
            checkAstDepth(conditional.falseExpression(), childDepth);
        } else if (expr instanceof UnaryExpression unary) {
            checkAstDepth(unary.expression(), childDepth);
        } else if (expr instanceof StructAccessExpression struct) {
            checkAstDepth(struct.left(), childDepth);
        } else if (expr instanceof CallExpression call) {
            for (int i = 0; i < call.arguments().size(); i++) {
                checkAstDepth(call.arguments().getExpression(i), childDepth);
            }
        } else if (expr instanceof ExecutionScopeExpression scope) {
            for (Expression statement : scope.expressions()) {
                checkAstDepth(statement, childDepth);
            }
        }
    }

    //
    // Parses an expression until it finds an unexpected token,
    // a semicolon, or an end-of-file token.
    //
    private @Nullable Expression next0() throws IOException {
        Token token = consume(lexer);

        if (token.kind() == TokenKind.EOF) {
            // reached end-of-file!
            return null;
        }

        if (token.kind() == TokenKind.ERROR) {
            // tokenization error!
            throw new ParseException("Found an invalid token (error): " + token.value(), cursor());
        }

        final Expression expression = parseCompoundExpression(lexer, -10);

        // check current token, should be a semicolon or an eof
        token = lexer.current();
        if (token.kind() != TokenKind.EOF && token.kind() != TokenKind.SEMICOLON) {
            throw new ParseException("Expected a semicolon, but was " + token, lexer.cursor());
        }

        return expression;
    }

    @Override
    public void close() throws IOException {
        this.lexer.close();
    }
}