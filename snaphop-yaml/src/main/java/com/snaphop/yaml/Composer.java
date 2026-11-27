package com.snaphop.yaml;

import com.snaphop.yaml.Parser.Event;
import java.math.BigInteger;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Turns events into plain Java values, one document at a time, without
/// recursion: maps, lists, strings, `Long`s (`BigInteger`s past a `long`),
/// `Double`s, `Boolean`s and nulls, with scalars resolved by YAML 1.2's
/// core schema.
final class Composer {

  private final Parser parser;
  private final DefaultYamlReader settings;
  private final Map<String, Anchored> anchors = new HashMap<>();
  private long nodes;

  /// An anchored node. A collection's is incomplete until its end, so that
  /// an alias inside it is refused rather than made into a cycle.
  private static final class Anchored {
    @Nullable Object value;
    /// The text of a scalar, for when the alias is a key; null for a collection.
    @Nullable String text;
    long size;
    /// How deep collections are nested in it: 0 for a scalar.
    int depth;
    boolean complete;
  }

  private static final class Frame {
    final Event start;
    final @Nullable List<@Nullable Object> list;
    final @Nullable Map<String, @Nullable Object> map;
    final @Nullable Anchored anchored;
    long size = 1;
    /// How deep collections are nested in it so far, itself included.
    int depth = 1;
    @Nullable String key;
    @Nullable Event keyEvent;

    Frame(Event start, @Nullable Anchored anchored) {
      this.start = start;
      this.anchored = anchored;
      if (start.type() == Parser.Type.SEQUENCE_START) {
        list = new ArrayList<>();
        map = null;
      } else {
        list = null;
        map = new LinkedHashMap<>();
      }
    }
  }

  Composer(Parser parser, DefaultYamlReader settings) {
    this.parser = parser;
    this.settings = settings;
  }

  /// Whether another document follows.
  boolean hasDocument() {
    if (parser.peek().type() == Parser.Type.STREAM_START) {
      parser.next();
    }
    return parser.peek().type() == Parser.Type.DOCUMENT_START;
  }

  Event peekEvent() {
    return parser.peek();
  }

  /// The next document's value. [#hasDocument()] must have said there is one.
  @Nullable Object document() {
    parser.next(); // DOCUMENT_START
    anchors.clear();
    nodes = 0;
    @Nullable Object value = node();
    parser.next(); // DOCUMENT_END
    return value;
  }

  private YamlException error(String problem, Event at) {
    return new YamlException(problem, at.line() + 1 + settings.lineOffset(), at.column() + 1);
  }

  private void count(long size, Event at) {
    nodes = nodes + size < 0 ? Long.MAX_VALUE : nodes + size;
    if (nodes > settings.maxNodes()) {
      throw error("The document has more than the limit of " + settings.maxNodes() + " nodes, counting each alias as its anchor's nodes", at);
    }
  }

  private @Nullable Object node() {
    ArrayDeque<Frame> stack = new ArrayDeque<>();
    while (true) {
      Event e = parser.next();
      @Nullable Object value;
      @Nullable String text;
      long size;
      int depth;
      switch (e.type()) {
        case SCALAR -> {
          count(1, e);
          value = scalar(e);
          text = e.value();
          size = 1;
          depth = 0;
          if (e.anchor() != null) {
            Anchored a = new Anchored();
            a.value = value;
            a.text = text;
            a.size = 1;
            a.complete = true;
            anchors.put(e.anchor(), a);
          }
        }
        case ALIAS -> {
          Anchored a = anchors.get(e.value());
          if (a == null) {
            throw error("The alias *" + e.value() + " has no anchor before it", e);
          }
          if (!a.complete) {
            throw error("The alias *" + e.value() + " is inside its own anchor", e);
          }
          if (stack.size() + a.depth > settings.maxDepth()) {
            throw error("The alias *" + e.value() + " puts collections nested deeper than the limit of " + settings.maxDepth(), e);
          }
          count(a.size, e);
          value = a.value;
          text = a.text;
          size = a.size;
          depth = a.depth;
        }
        case SEQUENCE_START, MAPPING_START -> {
          count(1, e);
          collectionTag(e);
          if (stack.size() >= settings.maxDepth()) {
            throw error("Collections are nested deeper than the limit of " + settings.maxDepth(), e);
          }
          Anchored a = null;
          if (e.anchor() != null) {
            a = new Anchored();
            anchors.put(e.anchor(), a);
          }
          stack.push(new Frame(e, a));
          continue;
        }
        case SEQUENCE_END, MAPPING_END -> {
          Frame f = stack.pop();
          if (f.list != null) {
            value = Collections.unmodifiableList(f.list);
          } else {
            value = Collections.unmodifiableMap(java.util.Objects.requireNonNull(f.map));
          }
          text = null;
          size = f.size;
          depth = f.depth;
          Anchored a = f.anchored;
          if (a != null) {
            a.value = value;
            a.size = size;
            a.depth = depth;
            a.complete = true;
          }
          e = f.start;
        }
        default -> throw new IllegalStateException("Unexpected event " + e.type());
      }
      Frame top = stack.peek();
      if (top == null) {
        return value;
      }
      top.size = top.size + size < 0 ? Long.MAX_VALUE : top.size + size;
      top.depth = Math.max(top.depth, depth + 1);
      if (top.list != null) {
        top.list.add(value);
      } else if (top.keyEvent == null) {
        if (text == null) {
          throw error("A mapping key must be a scalar, not a collection", e);
        }
        if (java.util.Objects.requireNonNull(top.map).containsKey(text)) {
          throw error("The key " + quote(text) + " is in this mapping twice", e);
        }
        top.key = text;
        top.keyEvent = e;
      } else {
        java.util.Objects.requireNonNull(top.map).put(java.util.Objects.requireNonNull(top.key), value);
        top.key = null;
        top.keyEvent = null;
      }
    }
  }

  static String quote(String text) {
    String shown = text.length() > 40 ? text.substring(0, 40) + "..." : text;
    StringBuilder b = new StringBuilder("\"");
    for (int i = 0; i < shown.length(); i++) {
      char c = shown.charAt(i);
      switch (c) {
        case '"' -> b.append("\\\"");
        case '\\' -> b.append("\\\\");
        case '\n' -> b.append("\\n");
        case '\t' -> b.append("\\t");
        default -> {
          if (c < 0x20) {
            b.append(String.format("\\u%04x", (int) c));
          } else {
            b.append(c);
          }
        }
      }
    }
    return b.append('"').toString();
  }

  // ---- tags

  private void collectionTag(Event e) {
    String tag = e.tag();
    if (tag == null || tag.equals("!")) {
      return;
    }
    String want = e.type() == Parser.Type.SEQUENCE_START ? "seq" : "map";
    if (tag.startsWith(Parser.CORE)) {
      String name = tag.substring(Parser.CORE.length());
      if (name.equals(want)) {
        return;
      }
      if (isCoreName(name) || name.equals("seq") || name.equals("map")) {
        throw error("!!" + name + " can't be a " + (want.equals("seq") ? "sequence" : "mapping"), e);
      }
    }
    unknownTag(tag, e);
  }

  private static boolean isCoreName(String name) {
    return switch (name) {
      case "str", "int", "float", "bool", "null" -> true;
      default -> false;
    };
  }

  private void unknownTag(String tag, Event e) {
    if (settings.unknownTags() == YamlReader.UnknownTags.REFUSE) {
      throw error("The tag " + showTag(tag) + " isn't one of YAML's core schema", e);
    }
  }

  static String showTag(String tag) {
    if (tag.startsWith(Parser.CORE)) {
      return "!!" + tag.substring(Parser.CORE.length());
    }
    if (tag.startsWith("!")) {
      return tag;
    }
    return "!<" + tag + ">";
  }

  // ---- scalars

  private @Nullable Object scalar(Event e) {
    String tag = e.tag();
    String v = e.value();
    if (tag == null) {
      return e.style() == Scanner.PLAIN ? plain(v, e) : v;
    }
    if (tag.equals("!")) {
      return v;
    }
    if (tag.startsWith(Parser.CORE)) {
      String name = tag.substring(Parser.CORE.length());
      switch (name) {
        case "str" -> {
          return v;
        }
        case "null" -> {
          if (isNull(v)) {
            return null;
          }
          throw error("!!null can't be " + quote(v), e);
        }
        case "bool" -> {
          Boolean b = bool(v);
          if (b == null) {
            throw error("!!bool can't be " + quote(v), e);
          }
          return b;
        }
        case "int" -> {
          Object i = integer(v, e);
          if (i == null) {
            throw error("!!int can't be " + quote(v), e);
          }
          return i;
        }
        case "float" -> {
          Object f = floating(v, e);
          if (f == null) {
            throw error("!!float can't be " + quote(v), e);
          }
          return f;
        }
        case "seq", "map" -> throw error("!!" + name + " can't be a scalar", e);
        default -> {
          // fall through to unknown
        }
      }
    }
    unknownTag(tag, e);
    return e.style() == Scanner.PLAIN ? plain(v, e) : v;
  }

  private @Nullable Object plain(String v, Event e) {
    if (isNull(v)) {
      return null;
    }
    Boolean b = bool(v);
    if (b != null) {
      return b;
    }
    Object i = integer(v, e);
    if (i != null) {
      return i;
    }
    Object f = floating(v, e);
    if (f != null) {
      return f;
    }
    return v;
  }

  static boolean isNull(String v) {
    return switch (v) {
      case "", "~", "null", "Null", "NULL" -> true;
      default -> false;
    };
  }

  static @Nullable Boolean bool(String v) {
    return switch (v) {
      case "true", "True", "TRUE" -> Boolean.TRUE;
      case "false", "False", "FALSE" -> Boolean.FALSE;
      default -> null;
    };
  }

  private static boolean digits(String v, int from, int to, int radix) {
    if (from >= to) {
      return false;
    }
    for (int i = from; i < to; i++) {
      char c = v.charAt(i);
      int d = c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : 99;
      if (d >= radix) {
        return false;
      }
    }
    return true;
  }

  private void checkLength(String v, Event e) {
    if (v.length() > settings.maxNumberLength()) {
      throw error("The number " + quote(v) + " is longer than the limit of " + settings.maxNumberLength() + " characters", e);
    }
  }

  /// `[-+]?[0-9]+`, `0o[0-7]+` or `0x[0-9a-fA-F]+`.
  private @Nullable Object integer(String v, Event e) {
    int radix;
    int from;
    if (v.startsWith("0o")) {
      radix = 8;
      from = 2;
    } else if (v.startsWith("0x")) {
      radix = 16;
      from = 2;
    } else {
      radix = 10;
      from = v.startsWith("-") || v.startsWith("+") ? 1 : 0;
    }
    if (!digits(v, from, v.length(), radix)) {
      return null;
    }
    checkLength(v, e);
    String digits = radix == 10 ? v : v.substring(from);
    // Digits that always fit a long: 18 decimal, 15 hexadecimal, 20 octal.
    int safe = radix == 10 ? 18 : radix == 16 ? 15 : 20;
    if (v.length() - from <= safe) {
      return Long.parseLong(digits, radix);
    }
    BigInteger big = new BigInteger(digits, radix);
    return big.bitLength() < 64 ? (Object) big.longValue() : big;
  }

  /// `[-+]?(\.[0-9]+|[0-9]+(\.[0-9]*)?)([eE][-+]?[0-9]+)?`, `[-+]?\.inf` or `.nan`
  /// (in three capitalizations each).
  private @Nullable Object floating(String v, Event e) {
    int i = v.startsWith("-") || v.startsWith("+") ? 1 : 0;
    String rest = v.substring(i);
    switch (rest) {
      case ".inf", ".Inf", ".INF" -> {
        return v.startsWith("-") ? Double.NEGATIVE_INFINITY : Double.POSITIVE_INFINITY;
      }
      case ".nan", ".NaN", ".NAN" -> {
        return i == 0 ? Double.NaN : null;
      }
      default -> {
        // a number
      }
    }
    int n = v.length();
    int intStart = i;
    i = skipDigits(v, i);
    boolean intDigits = i > intStart;
    if (i < n && v.charAt(i) == '.') {
      int fracStart = ++i;
      i = skipDigits(v, i);
      if (!intDigits && i == fracStart) {
        return null;
      }
    } else if (!intDigits) {
      return null;
    }
    if (i < n && (v.charAt(i) == 'e' || v.charAt(i) == 'E')) {
      i++;
      if (i < n && (v.charAt(i) == '-' || v.charAt(i) == '+')) {
        i++;
      }
      int expStart = i;
      i = skipDigits(v, i);
      if (i == expStart) {
        return null;
      }
    }
    if (i != n) {
      return null;
    }
    checkLength(v, e);
    return Double.parseDouble(v);
  }

  private static int skipDigits(String v, int i) {
    while (i < v.length() && v.charAt(i) >= '0' && v.charAt(i) <= '9') {
      i++;
    }
    return i;
  }
}
