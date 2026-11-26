package com.snaphop.yaml.test;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/// The YAML test suite's cases (`test/corpus/yaml-test-suite`), and values
/// put in one form to compare.
final class Suite {

  static final Path DIR = Path.of("../corpus/yaml-test-suite");

  record Case(String id, String name, String yaml, boolean error, @Nullable String json) {}

  private Suite() {}

  static List<Case> cases() {
    try (Stream<Path> files = Files.walk(DIR)) {
      return files.filter(p -> p.getFileName().toString().equals("in.yaml")).sorted().map(Suite::load).toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  private static Case load(Path inYaml) {
    Path dir = Objects.requireNonNull(inYaml.getParent());
    try {
      Path json = dir.resolve("in.json");
      return new Case(
          DIR.relativize(dir).toString(),
          Files.readString(dir.resolve("==="), StandardCharsets.UTF_8).strip(),
          Files.readString(inYaml, StandardCharsets.UTF_8),
          Files.exists(dir.resolve("error")),
          Files.exists(json) ? Files.readString(json, StandardCharsets.UTF_8) : null);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /// Integers as `Long` (or `BigInteger` past one), maps as ordered maps with
  /// the keys made strings, so values from any of the libraries compare.
  static @Nullable Object normalize(@Nullable Object v) {
    if (v instanceof Map<?, ?> m) {
      Map<String, @Nullable Object> out = new LinkedHashMap<>();
      for (Map.Entry<?, ?> e : m.entrySet()) {
        out.put(String.valueOf(e.getKey()), normalize(e.getValue()));
      }
      return out;
    }
    if (v instanceof List<?> l) {
      List<@Nullable Object> out = new ArrayList<>();
      for (Object o : l) {
        out.add(normalize(o));
      }
      return out;
    }
    if (v instanceof Integer || v instanceof Short || v instanceof Byte) {
      return ((Number) v).longValue();
    }
    if (v instanceof BigInteger b && b.bitLength() < 64) {
      return b.longValue();
    }
    if (v instanceof Float f) {
      return f.doubleValue();
    }
    return v;
  }

  /// Values with the keys as each library gives them (this library's are
  /// text; the oracles' are resolved, so `1: a` has the key `1`).
  static @Nullable Object normalizeValues(@Nullable Object v) {
    if (v instanceof Map<?, ?> m) {
      Map<@Nullable Object, @Nullable Object> out = new LinkedHashMap<>();
      for (Map.Entry<?, ?> e : m.entrySet()) {
        out.put(normalizeValues(e.getKey()), normalizeValues(e.getValue()));
      }
      return out;
    }
    if (v instanceof List<?> l) {
      List<@Nullable Object> out = new ArrayList<>();
      for (Object o : l) {
        out.add(normalizeValues(o));
      }
      return out;
    }
    return normalize(v);
  }

  /// This library's value and an oracle's are the same: equal values, maps'
  /// entries in the same order, and each key's text resolving to the
  /// oracle's key (`~` to null, `0x1F` to 31).
  static boolean sameResolvingKeys(@Nullable Object ours, @Nullable Object theirs) {
    if (ours instanceof Map<?, ?> a && theirs instanceof Map<?, ?> b) {
      if (a.size() != b.size()) {
        return false;
      }
      var ia = a.entrySet().iterator();
      var ib = b.entrySet().iterator();
      while (ia.hasNext()) {
        var ea = ia.next();
        var eb = ib.next();
        if (!keyResolvesTo(String.valueOf(ea.getKey()), eb.getKey()) || !sameResolvingKeys(ea.getValue(), eb.getValue())) {
          return false;
        }
      }
      return true;
    }
    if (ours instanceof List<?> a && theirs instanceof List<?> b) {
      if (a.size() != b.size()) {
        return false;
      }
      for (int i = 0; i < a.size(); i++) {
        if (!sameResolvingKeys(a.get(i), b.get(i))) {
          return false;
        }
      }
      return true;
    }
    return Objects.equals(ours, theirs);
  }

  /// The core schema, written again here so as not to trust the library's.
  static boolean keyResolvesTo(String text, @Nullable Object key) {
    if (key == null) {
      return List.of("", "~", "null", "Null", "NULL").contains(text);
    }
    if (key instanceof String k) {
      return k.equals(text);
    }
    if (key instanceof Boolean b) {
      return List.of(b ? "true" : "false", b ? "True" : "False", b ? "TRUE" : "FALSE").contains(text);
    }
    if (key instanceof Long || key instanceof BigInteger) {
      try {
        BigInteger v = text.startsWith("0x") ? new BigInteger(text.substring(2), 16)
            : text.startsWith("0o") ? new BigInteger(text.substring(2), 8)
            : new BigInteger(text);
        return v.equals(new BigInteger(key.toString()));
      } catch (NumberFormatException e) {
        return false;
      }
    }
    if (key instanceof Double d) {
      return String.valueOf(d).equals(text) || (text.matches("[-+]?[0-9.eE+-]+") && Double.parseDouble(text) == d);
    }
    return false;
  }

  /// Equal, and maps' keys in the same order.
  static boolean same(@Nullable Object a, @Nullable Object b) {
    return Objects.equals(a, b) && Objects.equals(String.valueOf(a), String.valueOf(b));
  }
}
