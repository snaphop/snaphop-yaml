/// Reads YAML 1.2 into plain Java values.
///
/// Start with [com.snaphop.yaml.Yaml] or [com.snaphop.yaml.YamlReader#builder()].
///
/// The module has no runtime dependencies. JSpecify nullness annotations are
/// part of the API but only needed at compile time, so the module requires them
/// as `static transitive`.
///
/// Thread safety: builders are the only mutable types. Readers are immutable
/// and thread-safe, and the maps and lists they return are unmodifiable.
module com.snaphop.yaml {
  exports com.snaphop.yaml;

  requires static transitive org.jspecify;
}
