package com.snaphop.yaml;

import java.util.List;
import org.jspecify.annotations.Nullable;

/// YAML 1.2 as plain Java values, read by a [YamlReader] with its defaults:
/// maps (in order, with string keys), lists, strings, `Long`s (`BigInteger`s
/// past a `long`), `Double`s, `Boolean`s and nulls.
///
/// The defaults set no limit on nodes or numbers. For YAML nobody vouches
/// for, use a [YamlReader] with [YamlReader.Builder#maxNodes(long)] and
/// [YamlReader.Builder#maxNumberLength(int)].
public final class Yaml {

  private static final YamlReader READER = YamlReader.builder().build();

  private Yaml() {}

  /// Reads a stream of at most one document.
  ///
  /// @param yaml the YAML
  /// @return the document's value, or null when there's no document
  /// @throws YamlException if it is refused, or has more than one document
  public static @Nullable Object read(String yaml) {
    return READER.read(yaml);
  }

  /// Reads every document of a stream.
  ///
  /// @param yaml the YAML
  /// @return each document's value, in order
  /// @throws YamlException if any document is refused
  public static List<@Nullable Object> readAll(String yaml) {
    return READER.readAll(yaml);
  }

  /// Reads a text file's front matter: a first line of `---`, a YAML mapping,
  /// and a line of `---` or `...`.
  ///
  /// @param text the whole file
  /// @return the mapping, empty when there's no front matter, and the rest
  ///     of the text
  /// @throws YamlException if the front matter is refused, isn't a mapping,
  ///     or has no line to end it
  public static YamlFrontMatter readFrontMatter(String text) {
    return READER.readFrontMatter(text);
  }
}
