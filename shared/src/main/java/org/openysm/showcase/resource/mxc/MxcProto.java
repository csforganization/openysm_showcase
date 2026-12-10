package org.openysm.showcase.resource.mxc;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** The protobuf fields used by the pinned MXC schema. Embedded messages borrow their enclosing bytes. */
final class MxcProto {
    private static final int MAX_FIELDS = 65_536;
    private static final int MAX_TEXT_BYTES = 256 << 10;
    private static final int VARINT = 0;
    private static final int FIXED64 = 1;
    private static final int LENGTH_DELIMITED = 2;
    private static final int FIXED32 = 5;
    private static final byte[] EMPTY = new byte[0];

    private final byte[] bytes;
    private final Map<Integer, List<Field>> fields = new HashMap<>();

    private MxcProto(byte[] bytes, int start, int end) throws IOException {
        this.bytes = bytes;
        var input = new Cursor(bytes, start, end);
        int count = 0;
        while (input.position < end) {
            if (++count > MAX_FIELDS) throw new IOException("Too many fields in an MXC message");
            long tag = input.varint();
            if (tag < 8 || tag > 0xffff_ffffL) throw new IOException("Invalid MXC protobuf field tag");
            int number = (int) (tag >>> 3);
            int type = (int) tag & 7;
            int offset = input.position;
            int length = 0;
            long value = 0;
            switch (type) {
                case VARINT -> value = input.varint();
                case FIXED64 -> input.skip(Long.BYTES);
                case LENGTH_DELIMITED -> {
                    long size = input.varint();
                    if (size < 0 || size > end - input.position) throw new IOException("Truncated MXC protobuf field");
                    offset = input.position;
                    length = (int) size;
                    input.skip(length);
                }
                case FIXED32 -> input.skip(Float.BYTES);
                default -> throw new IOException("Unsupported MXC protobuf wire type");
            }
            fields.computeIfAbsent(number, ignored -> new ArrayList<>()).add(new Field(type, offset, length, value));
        }
    }

    static MxcProto parse(byte[] data) throws IOException {
        return new MxcProto(data, 0, data.length);
    }

    boolean has(int number) {
        return fields.containsKey(number);
    }

    MxcProto requiredMessage(int number) throws IOException {
        MxcProto value = message(number);
        if (value == null) throw new IOException("Missing required MXC protobuf message");
        return value;
    }

    MxcProto message(int number) throws IOException {
        Field field = one(number, LENGTH_DELIMITED);
        return field == null ? null : message(field);
    }

    private MxcProto message(Field field) throws IOException {
        return new MxcProto(bytes, field.offset, field.offset + field.length);
    }

    List<MxcProto> messages(int number, int max) throws IOException {
        List<Field> matches = bounded(number, LENGTH_DELIMITED, max);
        if (matches.isEmpty()) return List.of();
        var result = new ArrayList<MxcProto>(matches.size());
        for (Field field : matches) result.add(message(field));
        return result;
    }

    byte[] bytes(int number, int max) throws IOException {
        Field field = one(number, LENGTH_DELIMITED);
        if (field == null) return EMPTY;
        if (field.length > max) throw new IOException("MXC field exceeds its byte limit");
        return Arrays.copyOfRange(bytes, field.offset, field.offset + field.length);
    }

    String text(int number, String fallback) throws IOException {
        return text(number, fallback, MAX_TEXT_BYTES);
    }

    String text(int number, String fallback, int maxBytes) throws IOException {
        Field field = one(number, LENGTH_DELIMITED);
        return field == null ? fallback : text(field, maxBytes);
    }

    List<String> strings(int number, int max) throws IOException {
        List<Field> matches = bounded(number, LENGTH_DELIMITED, max);
        if (matches.isEmpty()) return List.of();
        var result = new ArrayList<String>(matches.size());
        for (Field field : matches) result.add(text(field, MAX_TEXT_BYTES));
        return result;
    }

    private String text(Field field, int maxBytes) throws IOException {
        if (field.length > maxBytes) throw new IOException("MXC text exceeds its byte limit");
        if (field.length == 0) return "";
        try {
            return StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes, field.offset, field.length)).toString();
        } catch (CharacterCodingException e) {
            throw new IOException("Invalid UTF-8 in MXC text", e);
        }
    }

    long longInteger(int number, long fallback) throws IOException {
        Field field = one(number, VARINT);
        return field == null ? fallback : field.value;
    }

    int integer(int number, int fallback) throws IOException {
        Field field = one(number, VARINT);
        return field == null ? fallback : uint32(field.value);
    }

    boolean flag(int number, boolean fallback) throws IOException {
        int value = integer(number, fallback ? 1 : 0);
        if (value != 0 && value != 1) throw new IOException("Invalid MXC boolean");
        return value == 1;
    }

    float number(int number, float fallback) throws IOException {
        Field field = one(number, FIXED32);
        return field == null ? fallback : finiteFloat(field.offset);
    }

    float[] floats(int number, int max) throws IOException {
        List<Field> matches = bounded(number, LENGTH_DELIMITED, FIXED32, max);
        int count = 0;
        for (Field field : matches) {
            if (field.type == FIXED32) {
                count++;
            } else {
                if (field.length % Float.BYTES != 0) throw new IOException("Invalid packed MXC float array");
                count += field.length / Float.BYTES;
            }
            if (count > max) throw new IOException("Too many MXC floats");
        }
        float[] result = new float[count];
        int index = 0;
        for (Field field : matches) {
            int length = field.type == FIXED32 ? Float.BYTES : field.length;
            for (int offset = field.offset; offset < field.offset + length; offset += Float.BYTES) {
                result[index++] = finiteFloat(offset);
            }
        }
        return result;
    }

    int[] integers(int number, int max) throws IOException {
        List<Field> matches = bounded(number, LENGTH_DELIMITED, VARINT, max);
        int capacity = 0;
        for (Field field : matches) capacity += field.type == VARINT ? 1 : field.length;
        int[] values = new int[Math.min(capacity, max)];
        int count = 0;
        for (Field field : matches) {
            if (field.type == VARINT) {
                if (count == values.length) throw new IOException("Too many MXC integers");
                values[count++] = uint32(field.value);
                continue;
            }
            var input = new Cursor(bytes, field.offset, field.offset + field.length);
            while (input.position < input.end) {
                if (count == values.length) throw new IOException("Too many MXC integers");
                values[count++] = uint32(input.varint());
            }
        }
        return count == values.length ? values : Arrays.copyOf(values, count);
    }

    private float finiteFloat(int offset) throws IOException {
        int raw = (bytes[offset] & 0xff) | ((bytes[offset + 1] & 0xff) << 8)
                | ((bytes[offset + 2] & 0xff) << 16) | (bytes[offset + 3] << 24);
        float value = Float.intBitsToFloat(raw);
        if (!Float.isFinite(value)) throw new IOException("Non-finite MXC float");
        return value;
    }

    private Field one(int number, int type) throws IOException {
        List<Field> matches = bounded(number, type, 1);
        return matches.isEmpty() ? null : matches.getFirst();
    }

    private List<Field> bounded(int number, int type, int max) throws IOException {
        return bounded(number, type, type, max);
    }

    private List<Field> bounded(int number, int type, int alternateType, int max) throws IOException {
        List<Field> matches = fields.get(number);
        if (matches == null) return List.of();
        if (matches.size() > max) throw new IOException("Too many occurrences of an MXC protobuf field");
        for (Field field : matches) {
            if (field.type != type && field.type != alternateType) throw new IOException("Incorrect MXC protobuf wire type");
        }
        return matches;
    }

    private static int uint32(long value) throws IOException {
        if (value < 0 || value > 0xffff_ffffL) throw new IOException("Invalid MXC uint32 field");
        return (int) value;
    }

    private record Field(int type, int offset, int length, long value) {}

    private static final class Cursor {
        private final byte[] bytes;
        private final int end;
        private int position;

        Cursor(byte[] bytes, int position, int end) {
            this.bytes = bytes;
            this.position = position;
            this.end = end;
        }

        void skip(int length) throws IOException {
            if (length > end - position) throw new IOException("Truncated MXC protobuf field");
            position += length;
        }

        long varint() throws IOException {
            long value = 0;
            for (int shift = 0; shift <= 63; shift += 7) {
                if (position == end) throw new IOException("Truncated MXC protobuf integer");
                int part = bytes[position++] & 0xff;
                if (shift == 63 && part > 1) throw new IOException("Overflow in MXC protobuf integer");
                value |= (long) (part & 0x7f) << shift;
                if ((part & 0x80) == 0) return value;
            }
            throw new IOException("Overflow in MXC protobuf integer");
        }
    }
}
