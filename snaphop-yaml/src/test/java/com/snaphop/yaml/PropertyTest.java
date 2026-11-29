package com.snaphop.yaml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

/// Properties of random documents ([Writer]) that hold whatever the
/// document: front matter reads back as its mapping and body, line breaks
/// can be any of YAML's three, the limits refuse exactly what is past them
/// (aliases counted as what they stand for), and documents read one at a
/// time are the documents read all together.
///
/// `-Dfuzz.iterations=N` sets how many (3000 by default), `-Dfuzz.seed=N`
/// the first seed; a failure names the seed that reproduces it.
class PropertyTest {

  static final int ITERATIONS = FuzzTest.ITERATIONS;
  static final long SEED = Long.getLong("fuzz.seed", 1);

  /// A line that would end front matter, or start a directive.
  static final Pattern MARKER_LINE = Pattern.compile("(?m)^(---|\\.\\.\\.)[ \\t]*\\r?$|^%");

  /// A random mapping written as YAML that can be front matter: no line of
  /// its own is a document marker.
  static Map<String, @Nullable Object> randomMapping(Random r, StringBuilder yaml) {
    while (true) {
      Map<String, @Nullable Object> map = new LinkedHashMap<>();
      for (int n = r.nextInt(5); n > 0; n--) {
        map.put(Writer.randomKey(r), Writer.randomValue(r, 3));
      }
      String written = Writer.write(r, map);
      if (!MARKER_LINE.matcher(written).find()) {
        yaml.setLength(0);
        yaml.append(written);
        return map;
      }
    }
  }

  /// Front matter of any mapping, with any of the ways to write its fences,
  /// reads back as that mapping and exactly the body after it.
  @Test
  void frontMatterReadsBack() {
    for (int i = 0; i < ITERATIONS; i++) {
      long seed = SEED + i;
      Random r = random(seed);
      StringBuilder yaml = new StringBuilder();
      Map<String, @Nullable Object> map = randomMapping(r, yaml);
      String nl = pick(r, "\n", "\r\n", "\r");
      String body = randomBody(r, nl);
      String text = (r.nextInt(5) == 0 ? "﻿" : "") + "---" + pick(r, "", " ", "\t ") + nl
          + lineBreaks(yaml.toString(), nl) + (yaml.isEmpty() || yaml.toString().endsWith("\n") ? "" : nl)
          + pick(r, "---", "...", "--- ", "...\t") + (body.isEmpty() && r.nextBoolean() ? "" : nl) + body;
      YamlFrontMatter page;
      try {
        page = Yaml.readFrontMatter(text);
      } catch (YamlException e) {
        throw new AssertionError("seed " + seed + ": refused " + e.getMessage() + "\n" + text, e);
      }
      assertTrue(FuzzTest.same(map, page.data()), () -> "seed " + seed + ": read differently:\n" + text + "\nexpected " + map + "\nactual   " + page.data());
      assertEquals(body, page.body(), () -> "seed " + seed + ": the body\n" + text);
    }
  }

  /// An error in front matter is the error the same YAML has on its own,
  /// one line down for the `---` above it.
  @Test
  void frontMatterErrorsAreOneLineDown() {
    int refused = 0;
    for (int i = 0; i < ITERATIONS; i++) {
      long seed = SEED + i;
      Random r = random(seed);
      StringBuilder written = new StringBuilder();
      randomMapping(r, written);
      String damaged = FuzzTest.damage(r, written.toString());
      String yaml = damaged.endsWith("\n") || damaged.endsWith("\r") ? damaged : damaged + "\n";
      if (MARKER_LINE.matcher(yaml).find()) {
        continue;
      }
      YamlException alone;
      try {
        Object value = Yaml.read(yaml);
        if (value == null || value instanceof Map) {
          continue;
        }
        alone = new YamlException("Front matter must be a mapping", 1, 1);
      } catch (YamlException e) {
        alone = e;
      }
      String text = "---\n" + yaml + "---\nbody\n";
      YamlException framed = assertThrows(YamlException.class, () -> Yaml.readFrontMatter(text), () -> "seed " + seed + ":\n" + text);
      assertEquals(alone.problem(), framed.problem(), "seed " + seed);
      assertEquals(alone.line() + 1, framed.line(), () -> "seed " + seed + ": " + framed.getMessage() + "\n" + text);
      assertEquals(alone.column(), framed.column(), () -> "seed " + seed + ": " + framed.getMessage() + "\n" + text);
      refused++;
    }
    assertTrue(refused > ITERATIONS / 4, "refused " + refused);
  }

  /// Any document reads the same with its line feeds written as CR LF or
  /// CR, and fails with the same error at the same place.
  @Test
  void lineBreaksAreAllTheSame() {
    for (int i = 0; i < ITERATIONS; i++) {
      long seed = SEED + i;
      Random r = random(seed);
      String yaml = Writer.write(r, Writer.randomValue(r, 4));
      if (r.nextBoolean()) {
        yaml = FuzzTest.damage(r, yaml);
      }
      String nl = pick(r, "\r\n", "\r");
      String other = lineBreaks(yaml, nl);
      String outcome = outcome(yaml);
      String with = outcome(other);
      String original = yaml;
      assertEquals(visible(outcome), visible(with), () -> "seed " + seed + ": with " + (nl.length() == 2 ? "CR LF" : "CR") + " in " + visible(original));
    }
  }

  /// Limits refuse exactly the documents past them: `maxDepth(n)` those
  /// whose value has collections nested more than `n` deep, and
  /// `maxNodes(n)` those whose value has more than `n` nodes, each alias
  /// counted as what it stands for in both.
  @Test
  void limitsRefuseExactlyWhatIsPastThem() {
    for (int i = 0; i < ITERATIONS; i++) {
      long seed = SEED + i;
      Random r = random(seed);
      String yaml = r.nextInt(4) == 0 ? aliasesDeep(r) : Writer.write(r, Writer.randomValue(r, 4));
      Object value = Yaml.read(yaml);
      int depth = depth(value);
      long nodes = nodes(value);
      try {
        for (int limit : new int[] {depth - 1, depth, depth + 1, 1 + r.nextInt(depth + 2)}) {
          if (limit < 1) {
            continue;
          }
          YamlReader reader = YamlReader.builder().maxDepth(limit).build();
          assertEquals(depth > limit, refused(() -> reader.read(yaml), "Collections are nested deeper than the limit of " + limit,
              "The alias *{alias} puts collections nested deeper than the limit of " + limit), "maxDepth " + limit + ", depth " + depth);
        }
        for (long limit : new long[] {nodes - 1, nodes, nodes + 1, 1 + r.nextInt((int) Math.min(nodes + 2, 1_000_000))}) {
          if (limit < 1) {
            continue;
          }
          YamlReader reader = YamlReader.builder().maxNodes(limit).build();
          assertEquals(nodes > limit, refused(() -> reader.read(yaml), "The document has more than the limit of " + limit + " nodes, counting each alias as its anchor's nodes"), "maxNodes " + limit + ", nodes " + nodes);
        }
      } catch (AssertionError e) {
        throw new AssertionError("seed " + seed + ": " + e.getMessage() + "\n" + yaml, e);
      }
    }
  }

  /// A document whose aliases stand for collections inside collections, so
  /// that its value is deeper than any collection written in it.
  static String aliasesDeep(Random r) {
    StringBuilder b = new StringBuilder();
    int anchors = 1 + r.nextInt(4);
    for (int a = 0; a < anchors; a++) {
      int open = 1 + r.nextInt(4);
      b.append("a").append(a).append(": &x").append(a).append(' ').append("[".repeat(open));
      b.append(a == 0 ? "1" : "*x" + r.nextInt(a));
      b.append("]".repeat(open)).append('\n');
    }
    return b.toString();
  }

  /// Whether reading refused, with one of the `problems` once an alias's
  /// name is replaced by `{alias}`.
  static boolean refused(Runnable read, String... problems) {
    try {
      read.run();
      return false;
    } catch (YamlException e) {
      String problem = e.problem().replaceFirst("^The alias \\*\\S+ ", "The alias *{alias} ");
      if (!List.of(problems).contains(problem)) {
        assertEquals(problems[0], problem, "refused for another reason");
      }
      return true;
    }
  }

  /// How deep collections are nested in a value: 0 for a scalar.
  static int depth(@Nullable Object v) {
    return depth(v, new IdentityHashMap<>());
  }

  private static int depth(@Nullable Object v, IdentityHashMap<Object, Integer> known) {
    if (!(v instanceof Map<?, ?>) && !(v instanceof List<?>)) {
      return 0;
    }
    Integer d = known.get(v);
    if (d != null) {
      return d;
    }
    int most = 0;
    for (Object child : v instanceof Map<?, ?> m ? m.values() : (List<?>) v) {
      most = Math.max(most, depth(child, known));
    }
    known.put(v, most + 1);
    return most + 1;
  }

  /// The nodes of a value: one for each scalar (keys too) and collection,
  /// a value met twice counted twice.
  static long nodes(@Nullable Object v) {
    return nodes(v, new IdentityHashMap<>());
  }

  private static long nodes(@Nullable Object v, IdentityHashMap<Object, Long> known) {
    if (v instanceof Map<?, ?> || v instanceof List<?>) {
      Long n = known.get(v);
      if (n != null) {
        return n;
      }
      long count = 1;
      if (v instanceof Map<?, ?> m) {
        for (Object child : m.values()) {
          count += 1 + nodes(child, known);
        }
      } else {
        for (Object child : (List<?>) v) {
          count += nodes(child, known);
        }
      }
      known.put(v, count);
      return count;
    }
    return 1;
  }

  /// Documents written one after another, each after a `...` line, read as
  /// all of them in order, and each read alone is the same.
  @Test
  void documentsReadAloneAndTogether() {
    for (int i = 0; i < ITERATIONS; i++) {
      long seed = SEED + i;
      Random r = random(seed);
      List<@Nullable Object> values = new ArrayList<>();
      StringBuilder stream = new StringBuilder();
      for (int n = 1 + r.nextInt(4); n > 0; n--) {
        Object value = Writer.randomValue(r, 3);
        String yaml = Writer.write(r, value);
        values.add(value);
        if (!stream.isEmpty()) {
          stream.append(stream.charAt(stream.length() - 1) == '\n' ? "" : "\n").append("...\n");
        }
        stream.append(yaml);
        assertTrue(FuzzTest.same(Yaml.readAll(yaml), java.util.Collections.singletonList(value)), () -> "seed " + seed + ": alone\n" + yaml);
      }
      List<@Nullable Object> read;
      try {
        read = Yaml.readAll(stream.toString());
      } catch (YamlException e) {
        throw new AssertionError("seed " + seed + ": refused " + e.getMessage() + "\n" + stream, e);
      }
      assertTrue(FuzzTest.same(values, read), () -> "seed " + seed + ": together\n" + stream + "\nexpected " + values + "\nactual   " + read);
    }
  }

  /// The value, or the error, as text.
  static String outcome(String yaml) {
    try {
      return String.valueOf(Yaml.readAll(yaml));
    } catch (YamlException e) {
      return String.valueOf(e.getMessage());
    }
  }

  /// Text with its line breaks and tabs shown as escapes.
  static String visible(String text) {
    return text.replace("\r", "\\r").replace("\n", "\\n").replace("\t", "\\t");
  }

  /// The text with each line feed written as `nl`.
  static String lineBreaks(String text, String nl) {
    return text.replace("\r\n", "\n").replace("\n", nl);
  }

  /// A Markdown body, perhaps with lines that look like YAML or markers.
  static String randomBody(Random r, String nl) {
    String[] lines = {"# Title", "", "Some *text*.", "---", "...", "key: value", "- item", "  indented", "\t", "😀 é"};
    StringBuilder b = new StringBuilder();
    for (int n = r.nextInt(6); n > 0; n--) {
      b.append(lines[r.nextInt(lines.length)]);
      if (n > 1 || r.nextBoolean()) {
        b.append(nl);
      }
    }
    return b.toString();
  }

  /// A generator for a seed. `new Random(seed)` alone gives nearly the same
  /// first `nextInt(4)` for thousands of seeds in a row.
  static Random random(long seed) {
    return new Random(seed * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L);
  }

  @SafeVarargs
  static <T> T pick(Random r, T... choices) {
    return choices[r.nextInt(choices.length)];
  }
}
