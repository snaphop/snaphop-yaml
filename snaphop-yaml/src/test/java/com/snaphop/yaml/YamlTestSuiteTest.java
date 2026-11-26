package com.snaphop.yaml;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/// Every case of the YAML test suite (`test/corpus/yaml-test-suite`): the
/// events of each valid one exactly as its `test.event`, and each invalid
/// one refused.
class YamlTestSuiteTest {

  static final Path SUITE = Path.of("../test/corpus/yaml-test-suite");

  record Case(String id, String name, String yaml, boolean error, List<String> events) {}

  static List<Case> cases() {
    try (Stream<Path> files = Files.walk(SUITE)) {
      return files
          .filter(p -> p.getFileName().toString().equals("in.yaml"))
          .sorted()
          .map(YamlTestSuiteTest::load)
          .toList();
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static Case load(Path inYaml) {
    Path dir = java.util.Objects.requireNonNull(inYaml.getParent());
    try {
      String id = SUITE.relativize(dir).toString();
      String name = Files.readString(dir.resolve("==="), StandardCharsets.UTF_8).strip();
      String yaml = Files.readString(inYaml, StandardCharsets.UTF_8);
      boolean error = Files.exists(dir.resolve("error"));
      List<String> events = Files.readAllLines(dir.resolve("test.event"), StandardCharsets.UTF_8);
      return new Case(id, name, yaml, error, events);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  static final Path ERRORS = Path.of("src/test/resources/yaml-test-suite-errors.expected");

  /// Each invalid case's refusal, as `yaml-test-suite-errors.expected` has
  /// it (one line each: the case, a tab, the message), reviewed by hand.
  /// `-Dyaml.errors.write=true` writes the file instead, to review again.
  @Test
  void errorMessages() throws IOException {
    StringBuilder actual = new StringBuilder();
    for (Case c : cases()) {
      if (!c.error()) {
        continue;
      }
      String message;
      try {
        YamlReader.builder().unknownTags(YamlReader.UnknownTags.IGNORE).build().readAll(c.yaml());
        message = "(accepted)";
      } catch (YamlException e) {
        message = e.getMessage();
      }
      actual.append(c.id()).append('\t').append(message).append('\n');
    }
    if (Boolean.getBoolean("yaml.errors.write")) {
      Files.writeString(ERRORS, actual.toString(), StandardCharsets.UTF_8);
    }
    assertEquals(Files.readString(ERRORS, StandardCharsets.UTF_8), actual.toString());
  }

  @Test
  void events() {
    List<String> failures = new ArrayList<>();
    int passed = 0;
    for (Case c : cases()) {
      String verdict;
      try {
        List<String> events = Events.of(c.yaml());
        if (c.error()) {
          // Some refusals come after the events: when values are built.
          try {
            YamlReader.builder().unknownTags(YamlReader.UnknownTags.IGNORE).build().readAll(c.yaml());
            verdict = "accepted, should be refused";
          } catch (YamlException e) {
            verdict = null;
          }
        } else if (events.equals(c.events())) {
          verdict = null;
        } else {
          verdict = "events differ:\n    expected " + c.events() + "\n    actual   " + events;
        }
      } catch (YamlException e) {
        verdict = c.error() ? null : "refused: " + e.getMessage();
      } catch (RuntimeException e) {
        verdict = "threw " + e;
      }
      if (verdict == null) {
        passed++;
      } else {
        failures.add(c.id() + " (" + c.name() + "): " + verdict);
      }
    }
    System.out.println("YAML test suite: " + passed + " passed, " + failures.size() + " failed");
    assertEquals("", String.join("\n", failures));
  }
}
