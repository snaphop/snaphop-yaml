package com.snaphop.yaml.test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.snaphop.yaml.test.Oracles.Verdict;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/// Random values written every legal way ([Writer]), read by this library
/// and SnakeYAML Engine: where the engine reads one, it reads the same
/// values, but where one of its bugs explains the difference ([#engineBug]). Then the same documents damaged: how often
/// the two agree.
///
/// `-Dfuzz.iterations=N` sets how many (3000 by default); `-Doracle.show=true`
/// prints each disagreement.
class RandomOracleTest {

  static final int ITERATIONS = Integer.getInteger("fuzz.iterations", 3000);

  @Test
  void writtenEveryWay() {
    Random random = new Random(3);
    Map<String, Integer> tally = new TreeMap<>();
    for (int i = 0; i < ITERATIONS; i++) {
      Object value = Writer.randomValue(random, 4);
      String yaml = Writer.write(random, value);
      Verdict ours = Oracles.ours(yaml);
      Verdict engine = Oracles.engine(yaml);
      assertTrue(ours.accepted(), () -> "Refused:\n" + yaml + "\n" + ours);
      assertEquals(java.util.Collections.singletonList(Suite.normalizeValues(value)).toString(), String.valueOf(ours.documents()));
      String verdict;
      if (engine.accepted() && Suite.sameResolvingKeys(ours.documents(), engine.documents())) {
        verdict = "both read the same";
      } else {
        String bug = engineBug(yaml);
        assertTrue(bug != null, () -> "Read differently:\n" + yaml + "\n  ours   " + ours + "\n  engine " + engine);
        verdict = (engine.accepted() ? "read differently: " : "refused by the engine: ") + bug;
        show(yaml, ours, engine);
      }
      tally.merge(verdict, 1, Integer::sum);
    }
    tally.forEach((k, v) -> System.out.println("Random YAML, " + k + ": " + v));
  }

  @Test
  void damaged() {
    Random random = new Random(4);
    Map<String, Integer> tally = new TreeMap<>();
    for (int i = 0; i < ITERATIONS; i++) {
      String yaml = damage(random, Writer.write(random, Writer.randomValue(random, 4)));
      Verdict ours = Oracles.ours(yaml);
      Verdict engine = Oracles.engine(yaml);
      String p = TestSuiteOracleTest.pattern(ours, engine);
      tally.merge(p, 1, Integer::sum);
      if (!p.equals("AA=") && !p.equals("RR")) {
        show(yaml, ours, engine);
      }
    }
    System.out.println("Damaged random YAML (ours, engine; = same values, ! different): " + tally);
  }

  /// Why the engine may read this YAML differently from YAML 1.2, if one of
  /// its bugs could be the reason.
  static @org.jspecify.annotations.Nullable String engineBug(String yaml) {
    if (yaml.contains("\\L") || yaml.contains("\\P")) {
      return "it refuses the \\L and \\P escapes";
    }
    if (yaml.matches("(?s).*\\+\\.(inf|Inf|INF).*")) {
      return "it fails on +.inf";
    }
    if (yaml.contains("\u0085") || yaml.contains("\u2028") || yaml.contains("\u2029")) {
      return "it reads U+0085, U+2028 and U+2029 as line breaks, as YAML 1.1 did";
    }
    return null;
  }

  static void show(String yaml, Verdict ours, Verdict engine) {
    if (Boolean.getBoolean("oracle.show")) {
      System.out.println("----\n" + yaml + "\n  ours   " + ours + "\n  engine " + engine);
    }
  }

  /// The engine's refusal without the details, to count by kind.
  static String reason(Verdict v) {
    String r = String.valueOf(v.refusal());
    return r.replaceAll("[0-9]+", "N").replaceAll("'[^']*'|\"[^\"]*\"", "X");
  }

  static String damage(Random random, String yaml) {
    if (yaml.isEmpty()) {
      return "x";
    }
    StringBuilder b = new StringBuilder(yaml);
    int at = random.nextInt(b.length());
    String[] inserts = {" ", "\n", "\t", ":", "-", "#", "'", "\"", "[", "]", "{", "}", ",", "&", "*", "!", "|", ">", "?"};
    switch (random.nextInt(4)) {
      case 0 -> b.deleteCharAt(at);
      case 1 -> b.insert(at, inserts[random.nextInt(inserts.length)]);
      case 2 -> b.setCharAt(at, inserts[random.nextInt(inserts.length)].charAt(0));
      default -> b.setLength(at);
    }
    return b.toString();
  }
}
