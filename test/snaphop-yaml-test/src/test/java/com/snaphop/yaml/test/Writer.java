package com.snaphop.yaml.test;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import org.jspecify.annotations.Nullable;

/// A copy of the library tests' `Writer`. Writes a value as YAML in a way picked at random from the many legal
/// ones: block or flow collections, compact or indentless sequences,
/// explicit keys, all five scalar styles, number bases, tags, anchors and
/// aliases, comments and blank lines. Reading it back must give the value.
final class Writer {

  private final Random r;
  private final int step;
  private final StringBuilder out = new StringBuilder();
  private final List<Anchor> anchors = new ArrayList<>();
  private int anchorCount;

  private record Anchor(String name, @Nullable Object value) {}

  private Writer(Random r) {
    this.r = r;
    this.step = 1 + r.nextInt(4);
  }

  static String write(Random r, @Nullable Object value) {
    Writer w = new Writer(r);
    w.document(value);
    return w.out.toString();
  }

  // ---- random values

  static final String[] PIECES = {
    "a", "b", "z", "A", "word", " ", "  ", ":", "#", "-", "?", "'", "\"", "\\", "\n", "\t", "é", "😀", "[", "]", "{",
    "}", ",", "&", "*", "!", "|", ">", "%", "@", "`", "~", "true", "null", "1", "0x1F", "1e3", ".inf", "---", "...",
    " #", ": ", "\r", "\u0085", "\u2028", "\u00A0", "\u0007", "\uFEFF", "x: y", "- a", "0o7", "+1", "-.5", "No"
  };

  static @Nullable Object randomValue(Random r, int depth) {
    int kind = r.nextInt(depth > 0 ? 9 : 6);
    return switch (kind) {
      case 0 -> null;
      case 1 -> r.nextBoolean();
      case 2 -> randomInteger(r);
      case 3 -> randomDouble(r);
      case 4, 5 -> randomString(r);
      case 6 -> {
        List<@Nullable Object> list = new ArrayList<>();
        int n = r.nextInt(4);
        for (int i = 0; i < n; i++) {
          list.add(i > 0 && r.nextInt(6) == 0 ? list.get(r.nextInt(i)) : randomValue(r, depth - 1));
        }
        yield list;
      }
      default -> {
        Map<String, @Nullable Object> map = new LinkedHashMap<>();
        int n = r.nextInt(4);
        for (int i = 0; i < n; i++) {
          map.put(randomKey(r), randomValue(r, depth - 1));
        }
        yield map;
      }
    };
  }

  static Object randomInteger(Random r) {
    return switch (r.nextInt(5)) {
      case 0 -> (long) r.nextInt(100);
      case 1 -> r.nextLong();
      case 2 -> r.nextBoolean() ? Long.MAX_VALUE : Long.MIN_VALUE;
      case 3 -> new BigInteger(70 + r.nextInt(60), r).negate().subtract(BigInteger.valueOf(Long.MAX_VALUE));
      default -> new BigInteger(64 + r.nextInt(60), r).add(BigInteger.valueOf(Long.MAX_VALUE).add(BigInteger.ONE));
    };
  }

  static double randomDouble(Random r) {
    return switch (r.nextInt(6)) {
      case 0 -> r.nextInt(1000) / 8.0;
      case 1 -> Double.longBitsToDouble(r.nextLong()) * 0 + r.nextGaussian() * Math.pow(10, r.nextInt(40) - 20);
      case 2 -> r.nextBoolean() ? Double.POSITIVE_INFINITY : Double.NEGATIVE_INFINITY;
      case 3 -> Double.NaN;
      case 4 -> r.nextBoolean() ? -0.0 : 0.0;
      default -> r.nextDouble();
    };
  }

  static String randomString(Random r) {
    StringBuilder b = new StringBuilder();
    int n = r.nextInt(6);
    for (int i = 0; i < n; i++) {
      b.append(PIECES[r.nextInt(PIECES.length)]);
    }
    return b.toString();
  }

  static String randomKey(Random r) {
    return r.nextInt(4) == 0 ? randomString(r) : "k" + r.nextInt(1000);
  }

  // ---- documents

  private void document(@Nullable Object value) {
    if (r.nextInt(4) == 0) {
      out.append("# a comment\n");
    }
    boolean explicit = r.nextInt(3) == 0;
    if (r.nextInt(8) == 0) {
      out.append("%YAML 1.2\n");
      explicit = true;
    }
    if (explicit) {
      out.append("---");
      if (value instanceof Map<?, ?> || value instanceof List<?>) {
        if (r.nextBoolean() || isEmpty(value)) {
          node(value, -1, Ctx.INLINE);
        } else {
          out.append('\n');
          node(value, -1, Ctx.LINE_START);
        }
      } else {
        node(value, -1, Ctx.INLINE);
      }
    } else if (value instanceof Map<?, ?> || value instanceof List<?>) {
      node(value, -1, isEmpty(value) ? Ctx.INLINE : Ctx.LINE_START);
    } else {
      node(value, -1, Ctx.INLINE);
    }
    endLine();
    if (r.nextInt(5) == 0) {
      out.append("...\n");
    }
  }

  private static boolean isEmpty(@Nullable Object v) {
    return (v instanceof Map<?, ?> m && m.isEmpty()) || (v instanceof List<?> l && l.isEmpty());
  }

  /// Where a node is written. INLINE: after an indicator on the current
  /// line (`key:`, `-`, `---`); a block collection goes on the next lines.
  /// LINE_START: at the start of a line, a block collection at `indent + 1`.
  /// SEQ_ENTRY: after `- `, where a block collection may be compact.
  private enum Ctx {
    INLINE,
    LINE_START,
    SEQ_ENTRY,
    MAP_VALUE
  }

  private void endLine() {
    if (out.length() > 0 && out.charAt(out.length() - 1) != '\n') {
      if (r.nextInt(8) == 0) {
        out.append(" # note");
      }
      out.append('\n');
    }
  }

  private void spaces(int n) {
    out.append(" ".repeat(Math.max(0, n)));
  }

  private void betweenEntries(int indent) {
    int k = r.nextInt(12);
    if (k == 0 && !keepEnded) {
      out.append('\n');
    } else if (k == 1) {
      spaces(r.nextInt(Math.max(1, indent + 1)));
      out.append("# between\n");
    }
  }

  /// Writes the node; for INLINE, MAP_VALUE and SEQ_ENTRY the current line
  /// ends with an indicator. Leaves the output after the node's last line.
  private void node(@Nullable Object v, int indent, Ctx ctx) {
    Anchor alias = aliasFor(v);
    if (alias != null && ctx != Ctx.LINE_START) {
      out.append(" *").append(alias.name());
      endLine();
      return;
    }
    String anchor = null;
    if (r.nextInt(10) == 0) {
      anchor = "a" + anchorCount++;
    }
    if (v instanceof Map<?, ?> || v instanceof List<?>) {
      boolean flow = isEmpty(v) || r.nextInt(4) == 0;
      if (ctx == Ctx.LINE_START) {
        flow = false;
        anchor = null;
      }
      if (flow) {
        out.append(' ');
        if (anchor != null) {
          out.append('&').append(anchor).append(' ');
        }
        flowBody(v);
        endLine();
      } else {
        String prefix = anchor == null ? "" : " &" + anchor;
        if (v instanceof Map<?, ?> m) {
          blockMap(m, indent, ctx, prefix);
        } else {
          blockSeq((List<?>) v, indent, ctx, prefix);
        }
      }
    } else {
      out.append(' ');
      if (anchor != null) {
        out.append('&').append(anchor).append(' ');
      }
      scalar(v, indent, true);
      endLine();
    }
    if (anchor != null) {
      anchors.add(new Anchor(anchor, v));
    }
  }

  private @Nullable Anchor aliasFor(@Nullable Object v) {
    if (anchors.isEmpty() || r.nextInt(2) == 0) {
      return null;
    }
    for (Anchor a : anchors) {
      if (Objects.equals(a.value(), v) && String.valueOf(a.value()).equals(String.valueOf(v)) && sameTypes(a.value(), v)) {
        return a;
      }
    }
    return null;
  }

  private static boolean sameTypes(@Nullable Object a, @Nullable Object b) {
    return a == null ? b == null : b != null && a.getClass() == b.getClass();
  }

  private void blockMap(Map<?, ?> m, int indent, Ctx ctx, String prefix) {
    int at;
    if (ctx == Ctx.SEQ_ENTRY && prefix.isEmpty() && r.nextBoolean()) {
      // Compact: the first key on the line of the "- ".
      out.append(' ');
      at = out.length() - out.lastIndexOf("\n") - 1;
      boolean first = true;
      for (Map.Entry<?, ?> e : m.entrySet()) {
        if (!first) {
          betweenEntries(at);
          spaces(at);
        }
        first = false;
        entry(String.valueOf(e.getKey()), e.getValue(), at);
      }
      return;
    }
    out.append(prefix);
    endLine();
    at = ctx == Ctx.LINE_START ? indent + 1 : indent + step;
    for (Map.Entry<?, ?> e : m.entrySet()) {
      betweenEntries(at);
      spaces(at);
      entry(String.valueOf(e.getKey()), e.getValue(), at);
    }
  }

  private void entry(String key, @Nullable Object value, int indent) {
    if (r.nextInt(10) == 0) {
      // Explicit key.
      out.append('?');
      out.append(' ');
      key(key);
      endLine();
      spaces(indent);
      out.append(':');
      node(value, indent, Ctx.INLINE);
      return;
    }
    key(key);
    out.append(':');
    node(value, indent, Ctx.MAP_VALUE);
  }

  private void blockSeq(List<?> l, int indent, Ctx ctx, String prefix) {
    int at;
    if (ctx == Ctx.SEQ_ENTRY && prefix.isEmpty() && r.nextBoolean()) {
      out.append(' ');
      at = out.length() - out.lastIndexOf("\n") - 1;
      boolean first = true;
      for (Object o : l) {
        if (!first) {
          betweenEntries(at);
          spaces(at);
        }
        first = false;
        out.append('-');
        node(o, at, Ctx.SEQ_ENTRY);
      }
      return;
    }
    out.append(prefix);
    endLine();
    if (ctx == Ctx.LINE_START) {
      at = indent + 1;
    } else if (ctx == Ctx.MAP_VALUE && r.nextBoolean()) {
      at = Math.max(indent, 0); // indentless
    } else {
      at = indent + step;
    }
    for (Object o : l) {
      betweenEntries(at);
      spaces(at);
      out.append('-');
      node(o, at, Ctx.SEQ_ENTRY);
    }
  }

  // ---- flow collections

  private void flow(@Nullable Object v) {
    Anchor alias = aliasFor(v);
    if (alias != null) {
      out.append('*').append(alias.name());
      return;
    }
    flowBody(v);
  }

  /// A flow node that isn't an alias (it may have an anchor).
  private void flowBody(@Nullable Object v) {
    if (v instanceof Map<?, ?> m) {
      out.append('{');
      boolean first = true;
      for (Map.Entry<?, ?> e : m.entrySet()) {
        out.append(first ? "" : ",").append(r.nextBoolean() ? " " : "");
        first = false;
        boolean plain = flowKey(String.valueOf(e.getKey()));
        // After a quoted key, the value may follow the ':' with no space.
        out.append(plain || r.nextBoolean() ? ": " : ":");
        flow(e.getValue());
      }
      if (!first && r.nextInt(5) == 0) {
        out.append(',');
      }
      out.append(r.nextBoolean() ? " }" : "}");
    } else if (v instanceof List<?> l) {
      out.append('[');
      boolean first = true;
      for (Object o : l) {
        out.append(first ? "" : ",").append(r.nextBoolean() ? " " : "");
        first = false;
        flow(o);
      }
      if (!first && r.nextInt(5) == 0) {
        out.append(',');
      }
      out.append(r.nextBoolean() ? " ]" : "]");
    } else {
      scalar(v, -1, false);
    }
  }

  // ---- keys

  private void key(String key) {
    if (isSafePlain(key) && !looksSpecial(key) && r.nextInt(3) > 0) {
      out.append(key);
    } else if (singleQuotable(key) && r.nextBoolean()) {
      singleQuoted(key);
    } else {
      doubleQuoted(key);
    }
  }

  /// A key in a flow mapping; whether it was written plain.
  private boolean flowKey(String key) {
    if (isSafePlain(key) && !looksSpecial(key) && r.nextInt(3) > 0) {
      out.append(key);
      return true;
    }
    if (singleQuotable(key) && r.nextBoolean()) {
      singleQuoted(key);
    } else {
      doubleQuoted(key);
    }
    return false;
  }

  // ---- scalars

  private void scalar(@Nullable Object v, int indent, boolean block) {
    keepEnded = false;
    if (v == null) {
      String[] forms = {"null", "~", "Null", "NULL", "!!null ''", "!!null null"};
      out.append(forms[r.nextInt(forms.length)]);
    } else if (v instanceof Boolean b) {
      String s = b ? new String[] {"true", "True", "TRUE"}[r.nextInt(3)] : new String[] {"false", "False", "FALSE"}[r.nextInt(3)];
      out.append(r.nextInt(6) == 0 ? "!!bool " + s : s);
    } else if (v instanceof Long || v instanceof BigInteger) {
      out.append(integer(new BigInteger(v.toString())));
    } else if (v instanceof Double d) {
      out.append(floating(d));
    } else {
      string((String) v, indent, block);
    }
  }

  private String integer(BigInteger v) {
    int form = r.nextInt(7);
    if (v.signum() >= 0 && form == 0) {
      return (r.nextBoolean() ? "0x" + v.toString(16) : "0x" + v.toString(16).toUpperCase(java.util.Locale.ROOT)).replace("0X", "0x");
    }
    if (v.signum() >= 0 && form == 1) {
      return "0o" + v.toString(8);
    }
    if (v.signum() >= 0 && form == 2) {
      return "+" + v;
    }
    if (form == 3) {
      String s = v.toString();
      return s.startsWith("-") ? "-00" + s.substring(1) : "00" + s;
    }
    if (form == 4) {
      return "!!int " + v;
    }
    return v.toString();
  }

  private String floating(double d) {
    if (Double.isNaN(d)) {
      return new String[] {".nan", ".NaN", ".NAN"}[r.nextInt(3)];
    }
    if (Double.isInfinite(d)) {
      String inf = new String[] {".inf", ".Inf", ".INF"}[r.nextInt(3)];
      return d > 0 ? (r.nextBoolean() ? "+" + inf : inf) : "-" + inf;
    }
    String s = Double.toString(d);
    switch (r.nextInt(5)) {
      case 0 -> s = s.replace("E", "e");
      case 1 -> s = s.contains("E-") ? s : s.replace("E", "E+");
      case 2 -> s = s.startsWith("-") ? s : "+" + s;
      case 3 -> s = "!!float " + s;
      default -> {
        // as Java writes it
      }
    }
    return s;
  }

  private void string(String s, int indent, boolean block) {
    int choice = r.nextInt(6);
    if (choice == 0 && isSafePlain(s) && !looksSpecial(s)) {
      out.append(s);
    } else if (choice == 1 && isSafePlain(s)) {
      out.append(r.nextBoolean() ? "!!str " : "! ").append(r.nextBoolean() ? s : "'" + s.replace("'", "''") + "'");
    } else if (choice == 2 && singleQuotable(s)) {
      singleQuoted(s);
    } else if (choice == 3 && block && literalable(s)) {
      literal(s, indent);
    } else if (choice == 4 && block && foldable(s)) {
      folded(s, indent);
    } else {
      doubleQuoted(s);
    }
  }

  /// Plain anywhere, flow collections included.
  static boolean isSafePlain(String s) {
    if (s.isEmpty() || s.length() > 200 || s.startsWith("---") || s.startsWith("...")) {
      // At the start of a line, "--- " and "... " are document markers.
      return false;
    }
    char first = s.charAt(0);
    char last = s.charAt(s.length() - 1);
    if ("-?:,[]{}#&*!|>'\"%@` \t".indexOf(first) >= 0 || last == ' ' || last == '\t' || last == ':') {
      return false;
    }
    if (s.contains(": ") || s.contains(" #") || s.contains(":\t") || s.contains("\t#")) {
      return false;
    }
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if (c < 0x20 || c == 0x7F || c == '\u0085' || c == '\u2028' || c == '\u2029' || c == '\uFEFF' || ",[]{}".indexOf(c) >= 0
          || (c >= 0x80 && c <= 0x9F)) {
        return false;
      }
      if (c == ':' && i + 1 < s.length() && ",[]{}".indexOf(s.charAt(i + 1)) >= 0) {
        return false;
      }
    }
    return true;
  }

  /// Whether YAML 1.2's core schema reads it as something other than a
  /// string. Written again here so as not to trust the library's.
  static boolean looksSpecial(String s) {
    return s.matches("~|null|Null|NULL|true|True|TRUE|false|False|FALSE")
        || s.matches("[-+]?[0-9]+|0o[0-7]+|0x[0-9a-fA-F]+")
        || s.matches("[-+]?(\\.[0-9]+|[0-9]+(\\.[0-9]*)?)([eE][-+]?[0-9]+)?")
        || s.matches("[-+]?\\.(inf|Inf|INF)|\\.(nan|NaN|NAN)");
  }

  static boolean singleQuotable(String s) {
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      if ((c < 0x20 && c != '\t') || c == '\n' || c == '\r' || c == '\uFEFF') {
        return false;
      }
    }
    return !s.startsWith("\t") && !s.endsWith("\t");
  }

  private void singleQuoted(String s) {
    out.append('\'').append(s.replace("'", "''")).append('\'');
  }

  private void doubleQuoted(String s) {
    out.append('"');
    for (int i = 0; i < s.length(); i++) {
      char c = s.charAt(i);
      switch (c) {
        case '"' -> out.append("\\\"");
        case '\\' -> out.append("\\\\");
        case '\n' -> out.append("\\n");
        case '\t' -> out.append(r.nextBoolean() ? "\\t" : "\t");
        case '\r' -> out.append("\\r");
        case '\u0007' -> out.append("\\a");
        case '\u0085' -> out.append("\\N");
        case '\u2028' -> out.append("\\L");
        case '\u00A0' -> out.append(r.nextBoolean() ? "\\_" : "\u00A0");
        case ' ' -> out.append(r.nextInt(5) == 0 ? "\\ " : " ");
        case '/' -> out.append(r.nextBoolean() ? "\\/" : "/");
        default -> {
          if (c < 0x20) {
            out.append(String.format("\\x%02x", (int) c));
          } else if (c == '\uFEFF') {
            out.append("\\uFEFF");
          } else if (r.nextInt(10) == 0 && !Character.isSurrogate(c)) {
            out.append(String.format("\\u%04X", (int) c));
          } else {
            out.append(c);
          }
        }
      }
    }
    out.append('"');
  }

  /// The string without its trailing `\n`s. (A regular expression's `$`
  /// would also match before a final U+2028.)
  static String withoutTrailingBreaks(String s) {
    int end = s.length();
    while (end > 0 && s.charAt(end - 1) == '\n') {
      end--;
    }
    return s.substring(0, end);
  }

  static boolean literalable(String s) {
    String body = withoutTrailingBreaks(s);
    if (body.isEmpty() || body.startsWith("\n")) {
      return false;
    }
    for (int i = 0; i < body.length(); i++) {
      char c = body.charAt(i);
      if ((c < 0x20 && c != '\t' && c != '\n') || c == '\ufeff') {
        return false;
      }
    }
    return true;
  }

  /// A literal block scalar, its last line ended. The content is at
  /// `indent + step`; an indentation indicator says so when the first line
  /// starts with a space, and sometimes when it needn't.
  private void literal(String s, int indent) {
    String body = withoutTrailingBreaks(s);
    int trailing = s.length() - body.length();
    int at = Math.max(indent + step, 1);
    out.append('|');
    if (body.startsWith(" ") || r.nextInt(6) == 0) {
      out.append(at - Math.max(indent, 0));
    }
    out.append(trailing == 0 ? "-" : trailing == 1 ? "" : "+");
    out.append('\n');
    for (String line : body.split("\n", -1)) {
      if (!line.isEmpty()) {
        spaces(at);
        out.append(line);
      }
      out.append('\n');
    }
    for (int i = 1; i < trailing; i++) {
      out.append('\n');
    }
    keepEnded = trailing > 1;
  }

  /// Whether the last scalar written was a block scalar that keeps its
  /// trailing empty lines: a blank line after it would be one of them.
  private boolean keepEnded;

  static boolean foldable(String s) {
    String body = withoutTrailingBreaks(s);
    return !body.isEmpty() && body.matches("[a-zA-Z0-9é😀:#,]+( [a-zA-Z0-9é😀:#,]+)*");
  }

  private void folded(String s, int indent) {
    String body = withoutTrailingBreaks(s);
    int trailing = s.length() - body.length();
    int at = Math.max(indent + step, 1);
    out.append('>').append(trailing == 0 ? "-" : trailing == 1 ? "" : "+").append('\n');
    spaces(at);
    for (int i = 0; i < body.length(); i++) {
      char c = body.charAt(i);
      if (c == ' ' && r.nextInt(3) == 0) {
        out.append('\n');
        spaces(at);
      } else {
        out.append(c);
      }
    }
    out.append('\n');
    for (int i = 1; i < trailing; i++) {
      out.append('\n');
    }
    keepEnded = trailing > 1;
  }
}
