package com.snaphop.yaml;

import java.util.Map;
import org.jspecify.annotations.Nullable;

/// A text file's front matter and the rest of it, as
/// [YamlReader#readFrontMatter(String)] reads them.
///
/// @param data the front matter's mapping, unmodifiable, in order; empty when
///     the file has none
/// @param body the text after the front matter's closing line, or the whole
///     text when there is no front matter
public record YamlFrontMatter(Map<String, @Nullable Object> data, String body) {}
