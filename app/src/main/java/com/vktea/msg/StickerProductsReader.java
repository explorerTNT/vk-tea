package com.vktea.msg;

import android.util.JsonReader;
import android.util.JsonToken;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;

/** Reads the purchased catalogue one product at a time; irrelevant fields are discarded. */
final class StickerProductsReader {
    static final long MAX_BYTES = 32L * 1024 * 1024;
    static final int MAX_STRING_BYTES = 1024 * 1024;
    private static final int MAX_PRODUCTS = 500, MAX_ITEMS = 1000, MAX_DEPTH = 8, MAX_VALUE = 8192;
    static final class BodyLimitException extends IOException { }
    static final class Result {
        final List<StickerPack> packs;
        final Integer errorCode;
        Result(List<StickerPack> packs, Integer errorCode) { this.packs = packs; this.errorCode = errorCode; }
    }
    private StickerProductsReader() { }

    static Result read(InputStream input) throws Exception {
        VkStickerRepository.CatalogAccumulator catalog = new VkStickerRepository.CatalogAccumulator(true);
        Integer error = null;
        boolean foundItems = false;
        try (JsonReader reader = new JsonReader(new InputStreamReader(new LimitedInput(input), StandardCharsets.UTF_8))) {
            reader.beginObject();
            while (reader.hasNext()) {
                String name = reader.nextName();
                if ("error".equals(name) && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    error = readError(reader);
                } else if ("response".equals(name) && reader.peek() == JsonToken.BEGIN_OBJECT) {
                    reader.beginObject();
                    while (reader.hasNext()) {
                        if ("items".equals(reader.nextName()) && reader.peek() == JsonToken.BEGIN_ARRAY) {
                            foundItems = true;
                            reader.beginArray();
                            int count = 0;
                            while (reader.hasNext()) {
                                if (++count > MAX_PRODUCTS) throw new BodyLimitException();
                                if (reader.peek() == JsonToken.BEGIN_OBJECT) catalog.add(readObject(reader, 0));
                                else reader.skipValue();
                            }
                            reader.endArray();
                        } else reader.skipValue();
                    }
                    reader.endObject();
                } else reader.skipValue();
            }
            reader.endObject();
            if (reader.peek() != JsonToken.END_DOCUMENT) throw new IllegalArgumentException("Trailing data");
        }
        if (error != null) return new Result(null, error);
        if (!foundItems) throw new IllegalArgumentException("Missing products");
        return new Result(catalog.result(), null);
    }

    private static int readError(JsonReader reader) throws IOException {
        int code = 0;
        reader.beginObject();
        while (reader.hasNext()) {
            if ("error_code".equals(reader.nextName()) && (reader.peek() == JsonToken.NUMBER || reader.peek() == JsonToken.STRING)) {
                String raw = reader.nextString();
                try { code = Integer.parseInt(raw); } catch (NumberFormatException ignored) { code = 0; }
            } else reader.skipValue();
        }
        reader.endObject();
        return code;
    }

    private static JSONObject readObject(JsonReader reader, int depth) throws Exception {
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("Too deep");
        JSONObject result = new JSONObject();
        reader.beginObject();
        while (reader.hasNext()) {
            String name = reader.nextName();
            if (!wanted(name)) { reader.skipValue(); continue; }
            Object value = readValue(reader, name, depth + 1);
            result.put(name, value);
        }
        reader.endObject();
        return result;
    }
    private static Object readValue(JsonReader reader, String name, int depth) throws Exception {
        if (depth > MAX_DEPTH) throw new IllegalArgumentException("Too deep");
        switch (reader.peek()) {
            case BEGIN_OBJECT: return readObject(reader, depth);
            case BEGIN_ARRAY:
                JSONArray values = new JSONArray();
                int limit = "stickers".equals(name) ? MAX_ITEMS + 1 : 20;
                reader.beginArray();
                int n = 0;
                while (reader.hasNext()) {
                    if (n++ < limit) values.put(readValue(reader, name, depth + 1));
                    else reader.skipValue();
                }
                reader.endArray(); return values;
            case BOOLEAN: return reader.nextBoolean();
            case NULL: reader.nextNull(); return JSONObject.NULL;
            case NUMBER:
                String number = reader.nextString();
                if (number.length() > 64) throw new IllegalArgumentException("Number too long");
                try { return Long.valueOf(number); } catch (NumberFormatException ignored) {
                    try { return Double.valueOf(number); } catch (NumberFormatException invalid) { throw new IllegalArgumentException("Invalid number"); }
                }
            case STRING:
                String value = reader.nextString();
                if (value.length() > MAX_VALUE) throw new IllegalArgumentException("String too long");
                return value;
            default: throw new IllegalArgumentException("Unexpected token");
        }
    }
    private static boolean wanted(String name) {
        switch (name) {
            case "product": case "id": case "title": case "active": case "purchased": case "stickers":
            case "sticker_id": case "is_allowed": case "images": case "images_with_background":
            case "icon": case "photo_35": case "photo_70": case "photo_140": case "photo_296":
            case "url": case "width": case "height": return true;
            default: return false;
        }
    }
    private static final class LimitedInput extends FilterInputStream {
        private long remaining = MAX_BYTES;
        private int stringBytes, primitiveBytes, depth;
        private boolean inString, escaped;
        LimitedInput(InputStream input) { super(input); }
        @Override public int read() throws IOException {
            int value = super.read();
            if (value != -1) check(value);
            return value;
        }
        @Override public int read(byte[] b, int off, int len) throws IOException {
            if (len == 0) return 0;
            int count = in.read(b, off, (int) Math.min((long) len, remaining + 1));
            for (int i = 0; i < count; i++) check(b[off + i] & 255);
            return count;
        }
        private void check(int value) throws BodyLimitException {
            if (--remaining < 0) throw new BodyLimitException();
            if (!inString) {
                if (value == '"') { inString = true; stringBytes = 0; primitiveBytes = 0; escaped = false; }
                else if (value == ',' || value == ':' || value == '{' || value == '}'
                        || value == '[' || value == ']' || value == ' ' || value == '\n'
                        || value == '\r' || value == '\t') {
                    primitiveBytes = 0;
                    if ((value == '{' || value == '[') && ++depth > 128) throw new BodyLimitException();
                    if (value == '}' || value == ']') depth--;
                }
                else if (++primitiveBytes > MAX_STRING_BYTES) throw new BodyLimitException();
            } else if (escaped) {
                escaped = false;
                if (++stringBytes > MAX_STRING_BYTES) throw new BodyLimitException();
            } else if (value == '"') {
                inString = false;
            } else {
                if (++stringBytes > MAX_STRING_BYTES) throw new BodyLimitException();
                if (value == '\\') escaped = true;
            }
        }
    }
}
