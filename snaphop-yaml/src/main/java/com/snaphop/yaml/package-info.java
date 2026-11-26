/// Reads YAML 1.2 into plain Java values: no binding, no reflection, no
/// objects made from tags.
///
/// The types, in the order a caller meets them:
///
/// 1. [Yaml] reads with the defaults; [YamlReader] reads with limits.
/// 2. What is read is a plain Java value: a `Map<String, Object>` (in order),
///    `List<Object>`, `String`, `Long` or `BigInteger`, `Double`, `Boolean`
///    or null. [YamlFrontMatter] is a text file's front matter and body.
/// 3. [YamlException] reports YAML that is refused, with its line and column.
@org.jspecify.annotations.NullMarked
package com.snaphop.yaml;
