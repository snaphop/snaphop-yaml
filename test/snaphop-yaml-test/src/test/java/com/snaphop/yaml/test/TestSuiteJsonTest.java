package com.snaphop.yaml.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.snaphop.yaml.YamlReader;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/// The values of every valid case of the YAML test suite that has an
/// `in.json`, the same as that JSON (read by Jackson). Tags outside the core
/// schema are ignored, as the JSON does. JSON has one kind of number, so a
/// float with an integer's value equals that integer here.
class TestSuiteJsonTest {

  static final YamlReader READER = YamlReader.builder().unknownTags(YamlReader.UnknownTags.IGNORE).build();
  static final ObjectMapper JSON = new ObjectMapper();

  @Test
  void valuesAreTheJson() throws IOException {
    List<String> failures = new ArrayList<>();
    int compared = 0;
    for (Suite.Case c : Suite.cases()) {
      String json = c.json();
      if (c.error() || json == null) {
        continue;
      }
      List<Object> expected = new ArrayList<>();
      // One JSON value per document. (readValues would unwrap a top-level array.)
      try (JsonParser p = JSON.createParser(json)) {
        while (p.nextToken() != null) {
          expected.add(Suite.normalize(JSON.readValue(p, Object.class)));
        }
      }
      Object actual;
      try {
        actual = Suite.normalize(READER.readAll(c.yaml()));
      } catch (RuntimeException e) {
        failures.add(c.id() + " (" + c.name() + "): " + e);
        continue;
      }
      compared++;
      // JSON writes 450.00 as 450, and RR7F's in.json has its keys out of
      // the document's order, so this compares numbers by value and maps
      // without order.
      if (!java.util.Objects.equals(integral(expected), integral(actual))) {
        failures.add(c.id() + " (" + c.name() + "):\n    expected " + expected + "\n    actual   " + actual);
      }
    }
    System.out.println("YAML test suite JSON: " + compared + " compared, " + failures.size() + " failed");
    assertEquals("", String.join("\n", failures));
  }

  static @org.jspecify.annotations.Nullable Object integral(@org.jspecify.annotations.Nullable Object v) {
    if (v instanceof Double d && d == Math.rint(d) && !Double.isInfinite(d) && Math.abs(d) < 1e18) {
      return d.longValue();
    }
    if (v instanceof java.util.Map<?, ?> m) {
      java.util.Map<Object, Object> out = new java.util.HashMap<>();
      m.forEach((k, x) -> out.put(k, integral(x)));
      return out;
    }
    if (v instanceof List<?> l) {
      return l.stream().map(TestSuiteJsonTest::integral).toList();
    }
    return v;
  }
}
