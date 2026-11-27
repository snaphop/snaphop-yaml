package com.snaphop.yaml.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.core.json.JsonWriteFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.snaphop.yaml.Yaml;
import com.snaphop.yaml.YamlException;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/// JSON is YAML 1.2: random values written as JSON, by Jackson and by a
/// writer that picks among JSON's ways at random (white space, escapes,
/// surrogate pairs, `\/`), read by this library as the same values.
///
/// The one JSON this library refuses is a key longer than 1024 characters,
/// which YAML doesn't allow without `? `; the values here have short keys.
///
/// `-Dfuzz.iterations=N` sets how many (3000 by default).
class JsonIsYamlTest {

  static final int ITERATIONS = Integer.getInteger("fuzz.iterations", 3000);

  static final ObjectMapper COMPACT = JsonMapper.builder().build();
  static final ObjectMapper PRETTY = JsonMapper.builder().enable(SerializationFeature.INDENT_OUTPUT).build();
  static final ObjectMapper ASCII = JsonMapper.builder().enable(JsonWriteFeature.ESCAPE_NON_ASCII).build();

  @Test
  void jacksonsJson() throws Exception {
    Random random = new Random(31);
    for (int i = 0; i < ITERATIONS; i++) {
      Object value = jsonValue(random, Writer.randomValue(random, 4));
      ObjectMapper mapper = switch (random.nextInt(3)) {
        case 0 -> COMPACT;
        case 1 -> PRETTY;
        default -> ASCII;
      };
      check(mapper.writeValueAsString(value), value);
    }
  }

  @Test
  void jsonWrittenEveryWay() {
    Random random = new Random(32);
    for (int i = 0; i < ITERATIONS; i++) {
      Object value = jsonValue(random, Writer.randomValue(random, 4));
      StringBuilder json = new StringBuilder();
      space(random, json);
      write(random, json, value);
      space(random, json);
      check(json.toString(), value);
    }
  }

  static void check(String json, @Nullable Object value) {
    Object read;
    try {
      read = Yaml.read(json);
    } catch (YamlException e) {
      throw new AssertionError("Refused " + e.getMessage() + ":\n" + visible(json), e);
    }
    assertEquals(String.valueOf(Suite.normalizeValues(value)), String.valueOf(read), () -> "Read differently:\n" + visible(json));
    assertEquals(Suite.normalizeValues(value), read, () -> "Read differently:\n" + visible(json));
  }

  /// The value with what JSON can't write (infinities, NaN) made finite.
  static @Nullable Object jsonValue(Random random, @Nullable Object v) {
    if (v instanceof Double d && !Double.isFinite(d)) {
      return random.nextDouble();
    }
    if (v instanceof Map<?, ?> m) {
      Map<String, @Nullable Object> out = new LinkedHashMap<>();
      m.forEach((k, x) -> out.put((String) k, jsonValue(random, x)));
      return out;
    }
    if (v instanceof List<?> l) {
      List<@Nullable Object> out = new ArrayList<>();
      for (Object x : l) {
        out.add(jsonValue(random, x));
      }
      return out;
    }
    return v;
  }

  // ---- a JSON writer that takes every liberty JSON allows

  static void space(Random random, StringBuilder json) {
    if (random.nextInt(3) == 0) {
      for (int n = 1 + random.nextInt(3); n > 0; n--) {
        json.append(" \t\n\r".charAt(random.nextInt(4)));
        if (json.charAt(json.length() - 1) == '\r' && random.nextBoolean()) {
          json.append('\n');
        }
      }
    }
  }

  static void write(Random random, StringBuilder json, @Nullable Object v) {
    switch (v) {
      case null -> json.append("null");
      case Map<?, ?> m -> {
        json.append('{');
        boolean first = true;
        for (Map.Entry<?, ?> e : m.entrySet()) {
          if (!first) {
            space(random, json);
            json.append(',');
          }
          first = false;
          space(random, json);
          string(random, json, (String) e.getKey());
          space(random, json);
          json.append(':');
          space(random, json);
          write(random, json, e.getValue());
        }
        space(random, json);
        json.append('}');
      }
      case List<?> l -> {
        json.append('[');
        for (int i = 0; i < l.size(); i++) {
          if (i > 0) {
            space(random, json);
            json.append(',');
          }
          space(random, json);
          write(random, json, l.get(i));
        }
        space(random, json);
        json.append(']');
      }
      case String s -> string(random, json, s);
      case Double d -> json.append(switch (d == 0 ? 2 : random.nextInt(3)) {
        // Exactly, with a point or an exponent so that it is a float.
        case 0 -> new java.math.BigDecimal(d).toString().replaceFirst("^(-?[0-9]+)$", "$1.0");
        case 1 -> String.format(java.util.Locale.ROOT, "%.17e", d);
        default -> d.toString();
      });
      case BigInteger b -> json.append(b);
      default -> json.append(v);
    }
  }

  /// A JSON string, each character written raw or escaped at random.
  static void string(Random random, StringBuilder json, String s) {
    json.append('"');
    for (int i = 0; i < s.length(); ) {
      int cp = s.codePointAt(i);
      i += Character.charCount(cp);
      String shortEscape = switch (cp) {
        case '"' -> "\\\"";
        case '\\' -> "\\\\";
        case '\n' -> "\\n";
        case '\r' -> "\\r";
        case '\t' -> "\\t";
        case '\b' -> "\\b";
        case '\f' -> "\\f";
        case '/' -> "\\/";
        default -> null;
      };
      boolean mustEscape = cp == '"' || cp == '\\' || cp < 0x20;
      int way = random.nextInt(4);
      if (!mustEscape && way < 2) {
        json.appendCodePoint(cp);
      } else if (shortEscape != null && way < 3) {
        json.append(shortEscape);
      } else {
        for (char c : Character.toChars(cp)) {
          json.append(String.format(random.nextBoolean() ? "\\u%04x" : "\\u%04X", (int) c));
        }
      }
    }
    json.append('"');
  }

  static String visible(String text) {
    StringBuilder b = new StringBuilder();
    text.codePoints().forEach(c -> b.append(c == '\n' ? "\\n\n" : c < 0x20 || (c > 0x7e && c < 0xa0) ? String.format("\\u%04x", c) : Character.toString(c)));
    return b.toString();
  }
}
