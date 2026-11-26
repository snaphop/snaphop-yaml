package com.snaphop.yaml.test;

import com.snaphop.yaml.YamlException;
import com.snaphop.yaml.YamlReader;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;
import org.snakeyaml.engine.v2.schema.CoreSchema;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/// The same text read by this library and by the oracles, each as a verdict:
/// the documents read, or why it was refused.
final class Oracles {

  static final YamlReader OURS = YamlReader.builder().build();

  /// A verdict: the documents (normalized), or the refusal.
  record Verdict(@Nullable List<@Nullable Object> documents, @Nullable String refusal) {
    boolean accepted() {
      return documents != null;
    }

    @Override
    public String toString() {
      return documents != null ? String.valueOf(documents) : "refused: " + refusal;
    }
  }

  private Oracles() {}

  static Verdict ours(String yaml) {
    try {
      return accepted(OURS.readAll(yaml));
    } catch (YamlException e) {
      return new Verdict(null, e.getMessage());
    }
  }

  /// SnakeYAML Engine: YAML 1.2 with its core schema, refusing keys twice.
  static Verdict engine(String yaml) {
    LoadSettings settings = LoadSettings.builder()
        .setSchema(new CoreSchema())
        .setAllowDuplicateKeys(false)
        .setMaxAliasesForCollections(Integer.MAX_VALUE)
        .build();
    try {
      List<@Nullable Object> docs = new ArrayList<>();
      for (Object o : new Load(settings).loadAllFromString(yaml)) {
        docs.add(o);
      }
      return accepted(docs);
    } catch (RuntimeException | StackOverflowError e) {
      return new Verdict(null, e.getClass().getSimpleName() + ": " + firstLine(e.getMessage()));
    }
  }

  /// SnakeYAML: YAML 1.1, safe constructor, refusing keys twice.
  static Verdict snakeyaml(String yaml) {
    LoaderOptions options = new LoaderOptions();
    options.setAllowDuplicateKeys(false);
    options.setMaxAliasesForCollections(Integer.MAX_VALUE);
    try {
      List<@Nullable Object> docs = new ArrayList<>();
      for (Object o : new Yaml(new SafeConstructor(options)).loadAll(yaml)) {
        docs.add(o);
      }
      return accepted(docs);
    } catch (RuntimeException | StackOverflowError e) {
      return new Verdict(null, e.getClass().getSimpleName() + ": " + firstLine(e.getMessage()));
    }
  }

  private static Verdict accepted(List<@Nullable Object> docs) {
    @SuppressWarnings("unchecked")
    List<@Nullable Object> normalized = (List<@Nullable Object>) Suite.normalizeValues(docs);
    return new Verdict(normalized, null);
  }

  private static String firstLine(@Nullable String message) {
    if (message == null) {
      return "";
    }
    int nl = message.indexOf('\n');
    return nl < 0 ? message : message.substring(0, nl);
  }
}
