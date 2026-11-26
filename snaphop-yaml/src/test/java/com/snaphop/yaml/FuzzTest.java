package com.snaphop.yaml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.TreeMap;
import java.util.concurrent.TimeUnit;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/// Random values written every legal way ([Writer]) read back as
/// themselves; the same YAML damaged is read or refused with a
/// [YamlException], and nothing else.
///
/// `-Dfuzz.iterations=N` sets how many (3000 by default), `-Dfuzz.seed=N`
/// the random seed.
class FuzzTest {

  static final int ITERATIONS = Integer.getInteger("fuzz.iterations", 3000);

  /// Equal, with maps' keys in the same order.
  static boolean same(@Nullable Object a, @Nullable Object b) {
    return Objects.equals(a, b) && String.valueOf(a).equals(String.valueOf(b));
  }

  @Test
  void readsBackEveryWay() {
    Random random = new Random(Long.getLong("fuzz.seed", 1));
    for (int i = 0; i < ITERATIONS; i++) {
      Object value = Writer.randomValue(random, 4);
      String yaml = Writer.write(random, value);
      Object read;
      try {
        read = Yaml.read(yaml);
      } catch (YamlException e) {
        throw new AssertionError("Refused " + e.getMessage() + ":\n" + yaml + "\nfor " + value, e);
      }
      assertTrue(same(value, read), () -> "Read differently:\n" + yaml + "\nexpected " + value + "\nactual   " + read);
    }
  }

  @Test
  @Timeout(value = 2, unit = TimeUnit.MINUTES)
  void damageIsReadOrRefused() {
    Random random = new Random(Long.getLong("fuzz.seed", 1) + 1);
    Map<String, Integer> tally = new TreeMap<>();
    for (int i = 0; i < ITERATIONS; i++) {
      String yaml = damage(random, Writer.write(random, Writer.randomValue(random, 4)));
      String verdict;
      try {
        Yaml.readAll(yaml);
        verdict = "read";
      } catch (YamlException e) {
        verdict = "refused";
        assertEquals(e.getMessage(), e.problem() + " at line " + e.line() + ", column " + e.column());
      } catch (RuntimeException | StackOverflowError e) {
        throw new AssertionError("Not a YamlException for:\n" + yaml, e);
      }
      tally.merge(verdict, 1, Integer::sum);
    }
    System.out.println("Damaged YAML: " + tally);
  }

  static final String[] INSERTS = {
    " ", "\n", "\t", ":", "-", "#", "'", "\"", "[", "]", "{", "}", ",", "&", "*", "!", "|", ">", "?", "%", "@", "\\",
    "x", "---\n", "...\n", "\r", "- ", ": ", "!!", "&a ", "*a", "\\u00", "|+", ">-2", "%YAML 1.2\n", "%TAG ! !x\n"
  };

  static String damage(Random random, String yaml) {
    if (yaml.isEmpty()) {
      return INSERTS[random.nextInt(INSERTS.length)];
    }
    StringBuilder b = new StringBuilder(yaml);
    int at = random.nextInt(b.length());
    switch (random.nextInt(5)) {
      case 0 -> b.deleteCharAt(at);
      case 1 -> b.insert(at, INSERTS[random.nextInt(INSERTS.length)]);
      case 2 -> b.setCharAt(at, INSERTS[random.nextInt(INSERTS.length)].charAt(0));
      case 3 -> b.setLength(at);
      default -> {
        int start = b.lastIndexOf("\n", at) + 1;
        int end = b.indexOf("\n", at);
        String line = b.substring(start, end < 0 ? b.length() : end + 1);
        b.insert(start, line);
      }
    }
    return b.toString();
  }
}
