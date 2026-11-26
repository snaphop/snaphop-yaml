package com.snaphop.yaml.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.snaphop.yaml.test.Oracles.Verdict;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/// Every case of the YAML test suite read by this library, SnakeYAML Engine
/// (YAML 1.2) and SnakeYAML (YAML 1.1).
///
/// What is asserted, against SnakeYAML Engine: where both read a case, the
/// values are the same; where only the engine reads a valid case, this
/// library refuses it by design, for one of [#BY_DESIGN]. Every invalid case
/// is refused by this library (`YamlTestSuiteTest` in the library checks why).
/// Where the engine differs from the suite's own events, [#ENGINE_WRONG]
/// says how.
/// Agreement with SnakeYAML is counted, not asserted: YAML 1.1 resolves
/// `yes`, `0123` and dates differently.
///
/// `-Doracle.show=true` prints each disagreement.
class TestSuiteOracleTest {

  /// Refusals of valid YAML that are this library's choices.
  static final List<String> BY_DESIGN = List.of(
      "The tag ", // outside the core schema, unless unknownTags(IGNORE)
      "A mapping key must be a scalar", // keys are strings
      "The key " // twice in a mapping, as two empty keys are
      );

  /// Cases both read but the engine reads differently from the test
  /// suite's own events, with what the suite says. Checked to still differ,
  /// so that a fix in the engine is noticed.
  static final Map<String, String> ENGINE_WRONG = Map.of(
      "JEF9/02", "a kept (|+) block scalar of one line of spaces with no line break is \"\\n\"; the engine reads \"\"");

  @Test
  void againstTheOracles() {
    Map<String, Integer> tally = new TreeMap<>();
    List<String> failures = new ArrayList<>();
    for (Suite.Case c : Suite.cases()) {
      Verdict ours = Oracles.ours(c.yaml());
      Verdict engine = Oracles.engine(c.yaml());
      Verdict snake = Oracles.snakeyaml(c.yaml());
      String vsEngine = pattern(ours, engine);
      tally.merge((c.error() ? "invalid, " : "valid, ") + vsEngine + " engine, " + pattern(ours, snake) + " snakeyaml", 1, Integer::sum);
      String problem = null;
      if (c.error() && ours.accepted()) {
        problem = "accepted, but the case is invalid";
      } else if (vsEngine.equals("AA!") != ENGINE_WRONG.containsKey(c.id())) {
        problem = vsEngine.equals("AA!") ? "read differently" : "no longer read differently by the engine";
      } else if (!c.error() && vsEngine.equals("RA") && BY_DESIGN.stream().noneMatch(String.valueOf(ours.refusal())::startsWith)) {
        problem = "refused, but the engine reads it";
      }
      if (problem != null) {
        failures.add(c.id() + " (" + c.name() + "): " + problem + "\n  ours   " + ours + "\n  engine " + engine);
      }
      if (Boolean.getBoolean("oracle.show") && !vsEngine.equals("AA=") && !(c.error() && vsEngine.equals("RR"))) {
        System.out.println(c.id() + " (" + c.name() + ")" + (c.error() ? " invalid" : "") + "\n  ours   " + ours + "\n  engine " + engine);
      }
    }
    tally.forEach((k, v) -> System.out.println("YAML test suite, " + k + ": " + v));
    assertEquals("", String.join("\n", failures));
  }

  static String pattern(Verdict ours, Verdict theirs) {
    String p = (ours.accepted() ? "A" : "R") + (theirs.accepted() ? "A" : "R");
    if (ours.accepted() && theirs.accepted()) {
      p += Suite.sameResolvingKeys(ours.documents(), theirs.documents()) ? "=" : "!";
    }
    return p;
  }
}
