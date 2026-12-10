package org.openysm.showcase.resource.mxc;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Translates Semaweave Portable Program format 1 payloads into OpenYSM MoLang source.
 * The wire framing follows the pinned upstream PortableProgramStream. OpenYSM's parser still resolves
 * the host bindings and validates invocation arity for the emitted source.
 */
final class MxcPortableProgram {
    private static final int MAX_BYTES = 256 * 1024;
    private static final int MAX_SOURCE_BYTES = 256 * 1024;
    private static final int MAX_DEPTH = 64;
    private static final int MAX_NODES = 65_536;

    private static final int UNSET = 4;
    private static final int SYMBOL = 5;
    private static final int MEMBER = 6;
    private static final int INDEX = 7;
    private static final int BLOCK = 13;
    private static final int INSTANCE = 1;
    private static final int LOCAL = 2;
    private static final int EXTERNAL = 3;
    private static final int USER_FUNCTION = 4;

    private static final String ROAMING_PREFIX = "__ysm_roaming_";
    private static final Pattern IDENTIFIER = Pattern.compile("[a-z_][a-z0-9_]*");
    private static final Pattern SYMBOL_KEY = Pattern.compile("[a-z][a-z0-9_.-]*:[a-z_][a-z0-9_./-]*");
    private static final Set<String> KEYWORDS = Set.of("return", "break", "continue", "true", "false");
    private static final Set<String> DEBUG_STEPS = Set.of("debug_output_enabled", "debug_output_begin",
            "debug_output_append", "debug_output_end");
    private static final String[] UNARY_OPERATORS = {"!", "-", "+"};
    private static final String[] BINARY_OPERATORS = {"&&", "||", "<", "<=", ">", ">=", "==", "!=", "+", "-", "*", "/"};
    private static final MathCall[] MATH_OPERATORS = {
            new MathCall("abs", 1), new MathCall("clamp", 3), new MathCall("cos", 1), new MathCall("exp", 1),
            new MathCall("floor", 1), new MathCall("lerp", 3), new MathCall("max", 2), new MathCall("min_angle", 1),
            new MathCall("min", 2), new MathCall("mod", 2), new MathCall("pow", 2), new MathCall("round", 1),
            new MathCall("sin", 1), new MathCall("sqrt", 1)
    };

    private final byte[] bytes;
    private final boolean instruction;
    private final StringBuilder source = new StringBuilder();
    private int position;
    private int nodes;
    private int loopDepth;

    private MxcPortableProgram(byte[] bytes, boolean instruction) {
        this.bytes = bytes;
        this.instruction = instruction;
    }

    /** The caller checks the enclosing ProgramProto's format ID before supplying its bytecode field. */
    static String decode(byte[] bytes, boolean instruction) throws IOException {
        if (bytes == null || bytes.length == 0) {
            throw new IOException("Empty MXC PortableProgram payload");
        }
        if (bytes.length > MAX_BYTES) {
            throw new IOException("MXC PortableProgram byte limit exceeded");
        }
        return new MxcPortableProgram(bytes, instruction).readProgram();
    }

    private String readProgram() throws IOException {
        // In the official v1 codec the payload starts directly with the root count, followed by prefix nodes.
        int roots = readCount();
        if (roots == 0) {
            throw failure("missing program roots");
        }
        statements(roots, 1);
        if (position != bytes.length) {
            throw failure("trailing program bytes");
        }
        String result = source.toString();
        if (result.getBytes(StandardCharsets.UTF_8).length > MAX_SOURCE_BYTES) {
            throw failure("MoLang output limit exceeded");
        }
        return result;
    }

    private void node(int depth, Use use) throws IOException {
        if (depth > MAX_DEPTH) {
            throw failure("program nesting limit exceeded");
        }
        if (++nodes > MAX_NODES) {
            throw failure("program node limit exceeded");
        }
        int tag = readByte();
        if (use == Use.WRITE && tag != SYMBOL && tag != MEMBER) {
            throw failure(tag == INDEX ? "index assignment is unsupported" : "invalid assignment target");
        }
        // The legacy loop functions evaluate their body only when it parses as an execution scope.
        boolean wrapLoopBody = use == Use.LOOP_BODY && tag != BLOCK;
        if (wrapLoopBody) {
            emit("{");
            use = Use.STATEMENT;
        }
        int child = depth + 1;
        switch (tag) {
            case 1 -> floatLiteral();
            case 2 -> emit(readBoolean() ? "true" : "false");
            case 3 -> stringLiteral();
            case UNSET -> emit("{}"); // An empty execution scope evaluates to null, including under coalescing.
            case SYMBOL -> symbol(child, use);
            case MEMBER -> {
                // The legacy lexer requires a closing parenthesis before a dot on general postfix expressions.
                emit("(");
                node(child, Use.VALUE);
                emit(").");
                emit(readIdentifier());
            }
            case INDEX -> {
                emit("(");
                node(child, Use.VALUE);
                emit(")[");
                node(child, Use.VALUE);
                emit("]");
            }
            case 8 -> {
                String operator = UNARY_OPERATORS[readCode(UNARY_OPERATORS.length, "unary operator")];
                emit("(");
                emit(operator);
                node(child, Use.VALUE);
                emit(")");
            }
            case 9 -> binary(child, BINARY_OPERATORS[readCode(BINARY_OPERATORS.length, "binary operator")]);
            case 10 -> binary(child, "??");
            case 11 -> {
                emit("(");
                node(child, Use.VALUE);
                emit("?");
                Use arm = use.isStatement() ? Use.CONDITIONAL_ARM : Use.VALUE;
                node(child, arm);
                emit(":");
                node(child, arm);
                emit(")");
            }
            case 12 -> {
                boolean grouped = use != Use.STATEMENT;
                if (grouped) emit("(");
                node(child, Use.WRITE);
                emit("=");
                node(child, Use.VALUE);
                if (grouped) emit(")");
            }
            case BLOCK -> {
                emit("{");
                statements(readCount(), child);
                emit("}");
            }
            case 14 -> control(child, use);
            case 15 -> loop(child, null);
            case 16 -> {
                if (readByte() != LOCAL) {
                    throw failure("for_each target must be a local slot");
                }
                loop(child, local(readIdentifier(), Use.WRITE));
            }
            case 17 -> binary(child, "->");
            case 18 -> {
                MathCall math = MATH_OPERATORS[readCode(MATH_OPERATORS.length, "math operator")];
                int arguments = readCount();
                if (arguments != math.arity()) {
                    throw failure("invalid math operator arity");
                }
                emit("math.");
                emit(math.name());
                arguments(arguments, child);
            }
            default -> throw failure("unknown node tag " + tag);
        }
        if (wrapLoopBody) emit(";}");
    }

    private void floatLiteral() throws IOException {
        requireBytes(4);
        int bits = readByte() | readByte() << 8 | readByte() << 16 | readByte() << 24;
        float value = Float.intBitsToFloat(bits);
        if (!Float.isFinite(value)) {
            throw failure("non-finite float literal is unsupported");
        }
        // Keep negative zero and expand decimal exponents, which the legacy lexer cannot read.
        String text = Float.toString(value);
        String decimal = text.indexOf('E') < 0 ? text : new BigDecimal(text).toPlainString();
        emit(decimal.startsWith("-") ? "(" + decimal + ")" : decimal);
    }

    private void stringLiteral() throws IOException {
        String value = readText();
        if (value.indexOf('\'') >= 0) {
            throw failure("MoLang cannot quote a string containing an apostrophe");
        }
        emit("'");
        emit(value);
        emit("'");
    }

    private void symbol(int child, Use use) throws IOException {
        int domain = readByte();
        if (domain < INSTANCE || domain > USER_FUNCTION) {
            throw failure("unknown symbol domain " + domain);
        }
        String key = readText();
        int access = readByte();
        if (access != 0 && access != 1) {
            throw failure("unknown symbol access form " + access);
        }
        boolean invoke = access == 1;
        if (invoke && use == Use.WRITE) {
            throw failure("cannot assign to a symbol invocation");
        }
        switch (domain) {
            case INSTANCE -> {
                if (invoke) throw failure("instance slot invocation is unsupported");
                identifier(key);
                if (key.startsWith(ROAMING_PREFIX)) {
                    String member = key.substring(ROAMING_PREFIX.length());
                    identifier(member);
                    emit("v.roaming.");
                    emit(member);
                } else {
                    if (key.equals("roaming")) {
                        throw failure("plain instance slot conflicts with OpenYSM roaming storage");
                    }
                    emit("v.");
                    emit(key);
                }
            }
            case LOCAL -> {
                if (invoke) throw failure("local slot invocation is unsupported");
                emit(local(key, use));
            }
            case EXTERNAL, USER_FUNCTION -> {
                int count = invoke ? readCount() : 0;
                external(domain, key, invoke, use);
                if (invoke) arguments(count, child);
            }
        }
    }

    private String local(String name, Use use) throws IOException {
        identifier(name);
        if (name.equals("_this")) {
            throw failure("the MoLang this slot is unsupported");
        }
        if (name.equals("args")) {
            if (use == Use.WRITE) throw failure("cannot assign to the MoLang args binding");
            return "args";
        }
        return "t." + name;
    }

    private void external(int domain, String key, boolean invoke, Use use) throws IOException {
        if (!SYMBOL_KEY.matcher(key).matches()) {
            throw failure("invalid namespaced symbol key");
        }
        int separator = key.indexOf(':');
        String namespace = key.substring(0, separator);
        String name = key.substring(separator + 1);
        if (domain == USER_FUNCTION) {
            if (!namespace.equals("ysm.user-function") || !invoke) {
                throw failure("only direct ysm.user-function invocations are supported");
            }
            identifier(name);
            emit("fn.");
        } else {
            if (use == Use.WRITE && !namespace.equals("ysm.context")) {
                throw failure("only controller-context external symbols can be assigned");
            }
            identifier(name);
            String binding = switch (namespace) {
                case "math", "ysm", "ctrl", "tlm" -> namespace;
                case "query" -> {
                    if (DEBUG_STEPS.contains(name)) throw failure("Semaweave debug-output steps are unsupported");
                    yield "query";
                }
                case "ysm.context" -> {
                    if (invoke) throw failure("controller-context slot invocation is unsupported");
                    yield "context";
                }
                default -> throw failure("unsupported external symbol namespace " + namespace.substring(0, Math.min(namespace.length(), 48)));
            };
            emit(binding);
            emit(".");
        }
        emit(name);
    }

    private void binary(int child, String operator) throws IOException {
        emit("(");
        node(child, Use.VALUE);
        emit(operator);
        node(child, Use.VALUE);
        emit(")");
    }

    private void control(int child, Use use) throws IOException {
        int operation = readByte();
        if (!use.isStatement()) {
            throw failure("control flow requires a statement position");
        }
        switch (operation) {
            case 1 -> {
                boolean hasValue = readBoolean();
                if (hasValue) requireBytes(1);
                if (!hasValue || bytes[position] == UNSET) {
                    if (!instruction) throw failure("return without a value is unsupported");
                    // These call sites discard the result but still need to leave the current unit.
                    if (hasValue) {
                        if (child > MAX_DEPTH || ++nodes > MAX_NODES) throw failure("program limit exceeded");
                        position++;
                    }
                    emit("(return 0)");
                } else {
                    emit("(return ");
                    node(child, Use.VALUE);
                    emit(")");
                }
            }
            case 2, 3 -> {
                if (loopDepth == 0) throw failure("break and continue require a loop body");
                emit(operation == 2 ? "break" : "continue");
            }
            default -> throw failure("unknown control operator " + operation);
        }
    }

    private void loop(int child, String local) throws IOException {
        if (local == null) {
            emit("loop(");
        } else {
            emit("for_each(");
            emit(local);
            emit(",");
        }
        node(child, Use.VALUE);
        emit(",");
        loopDepth++;
        node(child, Use.LOOP_BODY);
        loopDepth--;
        emit(")");
    }

    private void statements(int count, int depth) throws IOException {
        for (int index = 0; index < count; index++) {
            node(depth, Use.STATEMENT);
            emit(";");
        }
    }

    private void arguments(int count, int depth) throws IOException {
        emit("(");
        for (int index = 0; index < count; index++) {
            if (index > 0) emit(",");
            node(depth, Use.VALUE);
        }
        emit(")");
    }

    private int readCount() throws IOException {
        int count = readVarInt();
        if (count > MAX_NODES - nodes) {
            throw failure("program node limit exceeded");
        }
        requireBytes(count);
        return count;
    }

    private String readIdentifier() throws IOException {
        return identifier(readText());
    }

    private String identifier(String name) throws IOException {
        if (!IDENTIFIER.matcher(name).matches() || KEYWORDS.contains(name)) {
            throw failure("identifier cannot be represented in MoLang");
        }
        return name;
    }

    private String readText() throws IOException {
        int length = readVarInt();
        requireBytes(length);
        try {
            var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, position, length)).toString();
            position += length;
            return text;
        } catch (CharacterCodingException invalidUtf8) {
            throw failure("invalid UTF-8 text");
        }
    }

    private int readCode(int size, String description) throws IOException {
        int code = readByte();
        if (code == 0 || code > size) {
            throw failure("unknown " + description + " " + code);
        }
        return code - 1;
    }

    private boolean readBoolean() throws IOException {
        int value = readByte();
        if (value > 1) throw failure("invalid boolean value");
        return value == 1;
    }

    private int readVarInt() throws IOException {
        int value = 0;
        for (int shift = 0; shift <= 28; shift += 7) {
            int part = readByte();
            if (shift == 28 && part > 7) {
                throw failure("unsigned varint overflow");
            }
            value |= (part & 0x7f) << shift;
            if ((part & 0x80) == 0) {
                if (shift > 0 && part == 0) throw failure("non-minimal unsigned varint");
                return value;
            }
        }
        throw failure("unsigned varint overflow");
    }

    private int readByte() throws IOException {
        requireBytes(1);
        return bytes[position++] & 0xff;
    }

    private void requireBytes(int count) throws IOException {
        if (count > bytes.length - position) {
            throw failure("truncated program payload");
        }
    }

    private void emit(String text) throws IOException {
        if (text.length() > MAX_SOURCE_BYTES - source.length()) {
            throw failure("MoLang output limit exceeded");
        }
        source.append(text);
    }

    private IOException failure(String reason) {
        return new IOException("MXC PortableProgram v1 at byte " + position + " - " + reason);
    }

    private enum Use {
        VALUE, WRITE, STATEMENT, CONDITIONAL_ARM, LOOP_BODY;

        boolean isStatement() {
            return this == STATEMENT || this == CONDITIONAL_ARM;
        }
    }

    private record MathCall(String name, int arity) {}
}
