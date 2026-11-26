package com.snaphop.yaml;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;

/// Reads YAML 1.2 into plain Java values: maps (in order, with string keys),
/// lists, strings, `Long`s (`BigInteger`s past a `long`), `Double`s,
/// `Boolean`s and nulls. Maps and lists are unmodifiable.
///
/// ```java
/// YamlReader reader = YamlReader.builder().maxNodes(100_000).maxNumberLength(1000).build();
/// Object value = reader.read(yaml);
/// ```
///
/// Scalars are resolved by YAML 1.2's core schema, so `yes`, `no`, `on` and
/// `off` are strings, as are dates; `0o17` is octal and `0x1F` hexadecimal.
///
/// It refuses, as [YamlException]s:
///
/// - YAML that isn't well-formed;
/// - a key twice in a mapping, and a key that is a collection;
/// - an alias to an anchor that isn't before it, or that it is inside;
/// - a tag other than the core schema's (`!!str`, `!!int`, `!!float`,
///   `!!bool`, `!!null`, `!!seq`, `!!map`) or the non-specific `!`, unless
///   [Builder#unknownTags(UnknownTags)] says to ignore them;
/// - a scalar its tag doesn't fit, such as `!!int ten`;
/// - anything past one of the reader's limits.
///
/// Readers are immutable and thread-safe.
public sealed interface YamlReader permits DefaultYamlReader {

  /// What to do with a tag outside the core schema, such as `!color` or
  /// YAML 1.1's `!!timestamp`.
  enum UnknownTags {
    /// Refuse the document.
    REFUSE,
    /// Read the node as if it had no tag: a plain scalar is resolved by the
    /// core schema, a quoted or block scalar is a string.
    IGNORE
  }

  /// A new builder: no limit on nodes or numbers, a depth of 100, and
  /// [UnknownTags#REFUSE].
  ///
  /// @return the builder
  static Builder builder() {
    return new Builder();
  }

  /// Reads a stream of at most one document.
  ///
  /// @param yaml the YAML
  /// @return the document's value, or null when there's no document
  /// @throws YamlException if it is refused, or has more than one document
  @Nullable Object read(String yaml);

  /// Reads every document of a stream.
  ///
  /// @param yaml the YAML
  /// @return each document's value, in order
  /// @throws YamlException if any document is refused
  List<@Nullable Object> readAll(String yaml);

  /// Reads the front matter at the start of a text file, as static site
  /// generators and Markdown tools write it: a first line of `---`, a YAML
  /// mapping, and a line of `---` or `...`.
  ///
  /// @param text the whole file
  /// @return the mapping, empty when there's no front matter, and the rest
  ///     of the text
  /// @throws YamlException if the front matter is refused, isn't a mapping,
  ///     or has no line to end it
  YamlFrontMatter readFrontMatter(String text);

  /// Configures a [YamlReader].
  final class Builder {

    private int maxDepth = 100;
    private long maxNodes = Long.MAX_VALUE;
    private int maxNumberLength = Integer.MAX_VALUE;
    private UnknownTags unknownTags = UnknownTags.REFUSE;

    private Builder() {}

    /// How deep collections may nest: 100 until set. A document that is a
    /// scalar has depth 0, a list of scalars depth 1.
    ///
    /// @param maxDepth 1 to 10,000
    /// @return this builder
    /// @throws IllegalArgumentException outside 1 to 10,000
    public Builder maxDepth(int maxDepth) {
      if (maxDepth < 1 || maxDepth > 10_000) {
        throw new IllegalArgumentException("maxDepth must be 1 to 10000: " + maxDepth);
      }
      this.maxDepth = maxDepth;
      return this;
    }

    /// How many nodes a document may have, counting each alias as all the
    /// nodes of its anchor: no limit until set.
    ///
    /// Aliases are read as the same Java object as their anchor, so a few
    /// lines of aliases to aliases (the "billion laughs") read quickly into
    /// little memory. Anything that walks the result, such as writing it
    /// as JSON, meets every node; this limit stops such a document first.
    ///
    /// @param maxNodes at least 1
    /// @return this builder
    /// @throws IllegalArgumentException under 1
    public Builder maxNodes(long maxNodes) {
      if (maxNodes < 1) {
        throw new IllegalArgumentException("maxNodes " + maxNodes + " is under 1");
      }
      this.maxNodes = maxNodes;
      return this;
    }

    /// How many characters a number may have: no limit until set. Reading a
    /// very long integer as a `BigInteger` takes time that grows faster
    /// than its length.
    ///
    /// @param maxNumberLength at least 1
    /// @return this builder
    /// @throws IllegalArgumentException under 1
    public Builder maxNumberLength(int maxNumberLength) {
      if (maxNumberLength < 1) {
        throw new IllegalArgumentException("maxNumberLength " + maxNumberLength + " is under 1");
      }
      this.maxNumberLength = maxNumberLength;
      return this;
    }

    /// What to do with tags outside the core schema: [UnknownTags#REFUSE]
    /// until set.
    ///
    /// @param unknownTags refuse or ignore
    /// @return this builder
    public Builder unknownTags(UnknownTags unknownTags) {
      this.unknownTags = Objects.requireNonNull(unknownTags);
      return this;
    }

    /// The reader.
    ///
    /// @return the reader
    public YamlReader build() {
      return new DefaultYamlReader(maxDepth, maxNodes, maxNumberLength, unknownTags, 0);
    }
  }
}

record DefaultYamlReader(int maxDepth, long maxNodes, int maxNumberLength, YamlReader.UnknownTags unknownTags, int lineOffset)
    implements YamlReader {

  private Composer composer(String yaml) {
    return new Composer(new Parser(new Scanner(yaml, lineOffset)), this);
  }

  @Override
  public @Nullable Object read(String yaml) {
    Composer c = composer(yaml);
    if (!c.hasDocument()) {
      return null;
    }
    Object value = c.document();
    if (c.hasDocument()) {
      Parser.Event e = c.peekEvent();
      throw new YamlException("Expected one document, but a second one starts here", e.line() + 1 + lineOffset, e.column() + 1);
    }
    return value;
  }

  @Override
  public List<@Nullable Object> readAll(String yaml) {
    Composer c = composer(yaml);
    List<@Nullable Object> documents = new ArrayList<>();
    while (c.hasDocument()) {
      documents.add(c.document());
    }
    return java.util.Collections.unmodifiableList(documents);
  }

  @Override
  public YamlFrontMatter readFrontMatter(String text) {
    int start = text.startsWith("\uFEFF") ? 1 : 0;
    int first = lineEnd(text, start);
    if (!isMarker(text, start, first, "---")) {
      return new YamlFrontMatter(Map.of(), text);
    }
    int lineStart = next(text, first);
    while (lineStart < text.length()) {
      int end = lineEnd(text, lineStart);
      if (isMarker(text, lineStart, end, "---") || isMarker(text, lineStart, end, "...")) {
        String yaml = text.substring(next(text, first), lineStart);
        DefaultYamlReader inner = new DefaultYamlReader(maxDepth, maxNodes, maxNumberLength, unknownTags, lineOffset + 1);
        Object value = inner.read(yaml);
        if (value == null) {
          value = Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
          throw new YamlException("Front matter must be a mapping", lineOffset + 2, 1);
        }
        @SuppressWarnings("unchecked")
        Map<String, @Nullable Object> data = (Map<String, @Nullable Object>) map;
        return new YamlFrontMatter(data, text.substring(next(text, end)));
      }
      lineStart = next(text, end);
    }
    throw new YamlException("The front matter has no line of '---' or '...' to end it", lineOffset + 1, 1);
  }

  /// Where the line that starts at `from` ends, before its line break.
  private static int lineEnd(String text, int from) {
    int i = from;
    while (i < text.length() && text.charAt(i) != '\n' && text.charAt(i) != '\r') {
      i++;
    }
    return i;
  }

  /// Past the line break at `end`, if there is one.
  private static int next(String text, int end) {
    if (end < text.length() && text.charAt(end) == '\r') {
      end++;
    }
    if (end < text.length() && text.charAt(end) == '\n') {
      end++;
    }
    return end;
  }

  /// A line of the marker, perhaps with white space after it.
  private static boolean isMarker(String text, int from, int to, String marker) {
    if (!text.startsWith(marker, from)) {
      return false;
    }
    for (int i = from + 3; i < to; i++) {
      if (text.charAt(i) != ' ' && text.charAt(i) != '\t') {
        return false;
      }
    }
    return true;
  }
}
