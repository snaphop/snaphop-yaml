package com.snaphop.yaml;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class YamlReaderTest {

  record Refused(String message) {}

  static Refused refused(String message) {
    return new Refused(message);
  }

  static Map<String, @Nullable Object> map(@Nullable Object... keysAndValues) {
    Map<String, @Nullable Object> m = new LinkedHashMap<>();
    for (int i = 0; i < keysAndValues.length; i += 2) {
      m.put((String) keysAndValues[i], keysAndValues[i + 1]);
    }
    return m;
  }

  static List<@Nullable Object> list(@Nullable Object... items) {
    return new ArrayList<@Nullable Object>(Arrays.asList(items));
  }

  /// What reading a stream with no document gives: null.
  enum Marker {
    NULL
  }

  static final Marker NULL = Marker.NULL;

  static Map<?, ?> asMap(@Nullable Object o) {
    return (Map<?, ?>) java.util.Objects.requireNonNull(o);
  }

  static List<?> asList(@Nullable Object o) {
    return (List<?>) java.util.Objects.requireNonNull(o);
  }

  /// One document and what the default reader makes of it: a value, or the
  /// exact message it is refused with.
  @SuppressWarnings("ImmutableEnumChecker") // the expected values are never changed
  enum Read {
    // Scalars: YAML 1.2's core schema.
    NULL_FORMS("[~, null, Null, NULL, '', !!null '']", list(null, null, null, null, "", null)),
    EMPTY_VALUE("a:", map("a", null)),
    BOOLEANS("[true, True, TRUE, false, False, FALSE]", list(true, true, true, false, false, false)),
    YAML_11_BOOLEANS_ARE_STRINGS("[yes, no, on, off, y, n, tRUE]", list("yes", "no", "on", "off", "y", "n", "tRUE")),
    INTEGERS("[0, -1, +2, 007, 0o17, 0x1F, 0xff]", list(0L, -1L, 2L, 7L, 15L, 31L, 255L)),
    INTEGER_EDGES(
        "[9223372036854775807, -9223372036854775808, 9223372036854775808, 0x7fffffffffffffff, 0x8000000000000000]",
        list(Long.MAX_VALUE, Long.MIN_VALUE, new BigInteger("9223372036854775808"), Long.MAX_VALUE, new BigInteger("9223372036854775808"))),
    LONG_INTEGERS_WITH_ZEROS("[000000000000000000001, 0o000000000000000000000001]", list(1L, 1L)),
    NOT_INTEGERS("[1_000, 0b101, 0x, 0o, 0o8, 0xg, '1', -0x1, +0o7, 1-2, ١٢]",
        list("1_000", "0b101", "0x", "0o", "0o8", "0xg", "1", "-0x1", "+0o7", "1-2", "١٢")),
    FLOATS("[1.5, -0.5, +.5, 1., 1e3, 1E-3, 1.5e+2, .inf, -.Inf, +.INF, .nan, .NaN, .NAN, -0.0]",
        list(1.5, -0.5, 0.5, 1.0, 1000.0, 0.001, 150.0, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY,
            Double.NaN, Double.NaN, Double.NaN, -0.0)),
    NOT_FLOATS("[., .e3, 1e, 1.5.5, -.nan, .infinity, 1e3.5, '1.5', e3, 1,5]",
        list(".", ".e3", "1e", "1.5.5", "-.nan", ".infinity", "1e3.5", "1.5", "e3", 1L, 5L)),
    DATES_ARE_STRINGS("2026-11-25", "2026-11-25"),
    STRINGS("[plain text, 'single ''quoted''', \"double \\\"quoted\\\"\", a:b, a#b]",
        list("plain text", "single 'quoted'", "double \"quoted\"", "a:b", "a#b")),
    ESCAPES("\"\\0\\a\\b\\t\\n\\v\\f\\r\\e\\ \\/\\\\\\N\\_\\L\\P\\x41\\u00e9\\U0001F600\"",
        "\0\u0007\b\t\n\u000b\f\r\u001b /\\\u0085\u00a0\u2028\u2029Aé😀"),
    FOLDING("a: one\n  two\n\n  three\nb: 'x\n\n   y'\nc: \"p \\\n  q\"", map("a", "one two\nthree", "b", "x\ny", "c", "p q")),
    LITERAL("a: |\n  one\n   two\n\n  three\n", map("a", "one\n two\n\nthree\n")),
    LITERAL_CHOMPING("- |-\n  a\n\n- |+\n  b\n\n- |\n  c\n\n", list("a", "b\n\n", "c\n")),
    FOLDED("a: >\n  one\n  two\n\n  three\n   indented\n  four\n", map("a", "one two\nthree\n indented\nfour\n")),
    INDENTATION_INDICATOR("- |2\n   leading space\n", list(" leading space\n")),
    TOP_LEVEL_LITERAL_AT_COLUMN_0("--- |\nfoo\n", "foo\n"),

    // Collections.
    BLOCK("a:\n  - 1\n  - b: 2\n    c: [3, {d: 4}]\ne: {}\n", map("a", list(1L, map("b", 2L, "c", list(3L, map("d", 4L)))), "e", map())),
    INDENTLESS_SEQUENCE("a:\n- 1\n- 2\nb: 3", map("a", list(1L, 2L), "b", 3L)),
    COMPACT("- - a\n  - b\n- c: 1\n  d: 2\n", list(list("a", "b"), map("c", 1L, "d", 2L))),
    EXPLICIT_KEYS("? a\n: 1\n? b\n", map("a", 1L, "b", null)),
    FLOW_PAIRS("[a: 1, b]", list(map("a", 1L), "b")),
    FLOW_ADJACENT_VALUES("{\"a\":1, 'b':[2], c: }", map("a", 1L, "b", list(2L), "c", null)),
    ORDER_KEPT("z: 1\na: 2\nm: 3", map("z", 1L, "a", 2L, "m", 3L)),

    // Keys are the text as written.
    KEYS_ARE_TEXT("1: a\ntrue: b\n~: c\n0x10: d\n\"q\": e\n: f", map("1", "a", "true", "b", "~", "c", "0x10", "d", "q", "e", "", "f")),
    KEY_TWICE("a: 1\nb: 2\na: 3", refused("The key \"a\" is in this mapping twice at line 3, column 1")),
    KEY_TWICE_WRITTEN_DIFFERENTLY("a: 1\n'a': 2", refused("The key \"a\" is in this mapping twice at line 2, column 1")),
    EMPTY_KEYS_TWICE(": 1\n: 2", refused("The key \"\" is in this mapping twice at line 2, column 1")),
    COLLECTION_KEY("? [a]\n: 1", refused("A mapping key must be a scalar, not a collection at line 1, column 3")),
    FLOW_COLLECTION_KEY("{[a]: 1}", refused("A mapping key must be a scalar, not a collection at line 1, column 2")),
    LONG_KEY_SHORTENED_IN_MESSAGES(
        "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa: 1\naaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa: 2",
        refused("The key \"aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa...\" is in this mapping twice at line 2, column 1")),
    KEY_WITH_CONTROLS_IN_MESSAGES("\"\\\"\\\\\\n\\t\\x01\": 1\n\"\\\"\\\\\\n\\t\\x01\": 2",
        refused("The key \"\\\"\\\\\\n\\t\\u0001\" is in this mapping twice at line 2, column 1")),

    // Anchors and aliases.
    ALIASES("a: &x [1, 2]\nb: *x\nc: &y 3\nd: *y", map("a", list(1L, 2L), "b", list(1L, 2L), "c", 3L, "d", 3L)),
    ALIAS_AS_KEY("- &k key\n- {*k : v}", list("key", map("key", "v"))),
    ALIAS_TO_NUMBER_AS_KEY("- &k 0x10\n- {*k : v}", list(16L, map("0x10", "v"))),
    ALIAS_TO_COLLECTION_AS_KEY("- &k [a]\n- {*k : v}", refused("A mapping key must be a scalar, not a collection at line 2, column 4")),
    ANCHOR_REDEFINED("- &x 1\n- *x\n- &x 2\n- *x", list(1L, 1L, 2L, 2L)),
    UNDEFINED_ALIAS("a: *nope", refused("The alias *nope has no anchor before it at line 1, column 4")),
    ALIAS_INSIDE_ITS_ANCHOR("&a [*a]", refused("The alias *a is inside its own anchor at line 1, column 5")),

    // Tags.
    CORE_TAGS("[!!str 1, !!int '2', !!float 3, !!bool 'true', !!null '', !!str , ! 4, !<tag:yaml.org,2002:int> 5]",
        list("1", 2L, 3.0, true, null, "", "4", 5L)),
    TAG_DIRECTIVE("%TAG !e! tag:yaml.org,2002:\n---\n- !e!int 7\n- !e!str 8", list(7L, "8")),
    CORE_COLLECTION_TAGS("--- !!map\na: !!seq [1]", map("a", list(1L))),
    TAG_DOES_NOT_FIT_INT("!!int ten", refused("!!int can't be \"ten\" at line 1, column 1")),
    TAG_DOES_NOT_FIT_FLOAT("!!float ten", refused("!!float can't be \"ten\" at line 1, column 1")),
    TAG_DOES_NOT_FIT_BOOL("!!bool yes", refused("!!bool can't be \"yes\" at line 1, column 1")),
    TAG_DOES_NOT_FIT_NULL("!!null x", refused("!!null can't be \"x\" at line 1, column 1")),
    SEQ_TAG_ON_SCALAR("!!seq x", refused("!!seq can't be a scalar at line 1, column 1")),
    MAP_TAG_ON_SEQUENCE("!!map [x]", refused("!!map can't be a sequence at line 1, column 1")),
    INT_TAG_ON_MAPPING("!!int {}", refused("!!int can't be a mapping at line 1, column 1")),
    LOCAL_TAG("!color red", refused("The tag !color isn't one of YAML's core schema at line 1, column 1")),
    YAML_11_TAG("!!timestamp 2026-11-25", refused("The tag !!timestamp isn't one of YAML's core schema at line 1, column 1")),
    VERBATIM_TAG("!<tag:example.com,2026:x> 1", refused("The tag !<tag:example.com,2026:x> isn't one of YAML's core schema at line 1, column 1")),
    LOCAL_TAG_ON_COLLECTION("!set {a}", refused("The tag !set isn't one of YAML's core schema at line 1, column 1")),
    UNDEFINED_TAG_HANDLE("!e!x 1", refused("The tag handle !e! isn't defined by a TAG directive at line 1, column 1")),

    // Documents.
    NO_DOCUMENT("# only a comment\n", NULL),
    EMPTY("", NULL),
    TWO_DOCUMENTS("a\n--- b", refused("Expected one document, but a second one starts here at line 2, column 1")),
    BOM("\uFEFFa: 1", map("a", 1L)),
    CRLF("a: 1\r\nb: |\r\n  x\r\n  y\r\n", map("a", 1L, "b", "x\ny\n")),
    CONTROL_CHARACTER("a: \u0001", refused("YAML can't contain the control character U+0001 at line 1, column 4")),
    LONE_SURROGATE("a: \uD800", refused("A lone surrogate U+D800 isn't a character at line 1, column 4")),
    LONE_LOW_SURROGATE("a: \uDC00b", refused("A lone surrogate U+DC00 isn't a character at line 1, column 4")),
    UNICODE("😀: é\nb: 😀", map("😀", "é", "b", "😀")),
    YAML_2("%YAML 2.0\n--- a", refused("YAML 2.0 isn't supported; this reads YAML 1.x at line 1, column 1")),
    YAML_1_1("%YAML 1.1\n--- yes", "yes"),
    RESERVED_DIRECTIVE("%FOO bar baz # ignored\n--- a", "a"),

    // Scanner refusals not in the test suite.
    BAD_ESCAPE("\"\\q\"", refused("'\\q' isn't an escape at line 1, column 2")),
    SHORT_HEX_ESCAPE("\"\\x4\"", refused("An escape needs 2 hexadecimal digits at line 1, column 2")),
    SURROGATE_ESCAPE("\"\\uD800\"", refused("An escape can't be a surrogate (U+D800) at line 1, column 2")),
    ESCAPE_PAST_UNICODE("\"\\U00110000\"", refused("An escape is past U+10FFFF at line 1, column 2")),
    UNCLOSED_SINGLE("'abc", refused("The input ended inside a quoted scalar at line 1, column 1")),
    BACKSLASH_AT_END("\"abc\\", refused("The input ended inside a quoted scalar at line 1, column 1")),
    EMPTY_ANCHOR("& a", refused("An anchor needs a name after '&' at line 1, column 2")),
    EMPTY_ALIAS("* a", refused("An alias needs a name after '*' at line 1, column 2")),
    EMPTY_VERBATIM_TAG("!<> a", refused("A verbatim tag ('!<...>') can't be empty at line 1, column 3")),
    UNCLOSED_VERBATIM_TAG("!<a a", refused("A verbatim tag needs a '>' to end it at line 1, column 4")),
    TAG_HANDLE_WITHOUT_NAME("!!", refused("The tag !! needs a name after it at line 1, column 3")),
    BAD_PERCENT_IN_TAG("!a%zz b", refused("A '%' in a tag must be followed by two hexadecimal digits at line 1, column 3")),
    PERCENT_ESCAPES_NOT_UTF8("!a%ff b", refused("A tag's '%' escapes aren't UTF-8 at line 1, column 6")),
    PERCENT_ESCAPES_UTF8("!<tag:yaml.org,2002:%73tr> 1", "1"),
    RESERVED_INDICATOR("@a", refused("'@' is reserved and can't start a plain scalar at line 1, column 1")),
    BACKQUOTE("`a", refused("'`' is reserved and can't start a plain scalar at line 1, column 1")),
    PERCENT_IN_DOCUMENT("--- %a", refused("'%' can't start a plain scalar; quote it at line 1, column 5")),
    BLOCK_SCALAR_IN_FLOW("[|]", refused("A block scalar ('|') can't be inside a flow collection at line 1, column 2")),
    CLOSES_NOTHING("]", refused("']' closes nothing at line 1, column 1")),
    BRACKET_IN_BLOCK_PLAIN("a ]", "a ]"),
    BLOCK_ENTRY_IN_FLOW("[- a]", refused("A block sequence entry ('- ') can't be inside a flow collection at line 1, column 2")),
    EXPLICIT_KEY_MID_LINE("a: ? b", refused("An explicit key ('?') isn't allowed here at line 1, column 4")),
    DIRECTIVE_WITHOUT_NAME("%\n---", refused("A directive needs a name after '%' at line 1, column 2")),
    TAG_DIRECTIVE_BAD_HANDLE("%TAG x y\n---", refused("'x' isn't a tag handle ('!', '!!' or '!name!') at line 1, column 1")),
    TAG_DIRECTIVE_ONE_PARAMETER("%TAG !e!\n---", refused("The TAG directive needs a handle and a prefix at line 1, column 1")),
    TAG_HANDLE_TWICE("%TAG !e! a\n%TAG !e! b\n---", refused("The tag handle !e! is defined twice at line 2, column 1")),
    UNCLOSED_FLOW("[a", refused("The input ended inside a flow collection at line 1, column 3")),
    TAB_INDENTATION("a:\n\t- b", refused("A tab can't be used for indentation, nor before a block collection's entry at line 2, column 2")),
    TAB_AT_START("\t- a", refused("A tab can't be used for indentation, nor before a block collection's entry at line 1, column 2")),
    TAB_BEFORE_EXPLICIT_KEY("?\t? a", refused("A tab can't be used for indentation, nor before a block collection's entry at line 1, column 3")),
    TAB_BEFORE_KEY("a: 1\n\tb: 2", refused("A tab can't be used for indentation, nor before a block collection's entry at line 2, column 2")),
    TAB_AFTER_ENTRY_BEFORE_SCALAR("-\t-1\n-\ta b", list(-1L, "a b")),
    TAB_AFTER_VALUE("a:\t1\nb:\t{c: 2}", map("a", 1L, "b", map("c", 2L))),

    // Characters and lines.
    CONTROL_CHARACTER_LATER("a\nb\n\u0001", refused("YAML can't contain the control character U+0001 at line 3, column 1")),
    NONCHARACTER("a: \uFFFE", refused("YAML can't contain the noncharacter U+FFFE at line 1, column 4")),
    NONCHARACTER_FFFF("a: \uFFFF", refused("YAML can't contain the noncharacter U+FFFF at line 1, column 4")),
    LONE_SURROGATE_AT_END("a\uD800", refused("A lone surrogate U+D800 isn't a character at line 1, column 2")),
    LONE_CR("a: 1\rb: [", refused("The input ended inside a flow collection at line 2, column 5")),
    CR_IN_VALUES("a: |\r  x\r  y\rb: 'p\r\r  q'", map("a", "x\ny\n", "b", "p\nq")),
    DEL_AND_C1_ALLOWED("\"\u007f\u0080\u009f\"", "\u007f\u0080\u009f"),

    // Empty nodes.
    EMPTY_EXPLICIT_KEYS("?\n? b\n", map("", null, "b", null)),
    EMPTY_EXPLICIT_VALUE("? a\n:\n? b", map("a", null, "b", null)),
    EMPTY_INDENTLESS_ENTRIES("a:\n-\n- b\n-\nc: 1", map("a", list(null, "b", null), "c", 1L)),
    EMPTY_ENTRIES("-\n- \n-", list(null, null, null)),
    EMPTY_FLOW_PAIRS("[?, ? : x, a:, : b, ?]", list(map("", null), map("", "x"), map("a", null), map("", "b"), map("", null))),
    EMPTY_FLOW_MAPPING_ENTRIES("{?, a, b: }", map("", null, "a", null, "b", null)),
    EMPTY_FLOW_MAPPING_KEY("{: c}", map("", "c")),
    FLOW_MAPPING_EXPLICIT("{? a : 1, ? b}", map("a", 1L, "b", null)),
    INDICATORS_IN_PLAIN("[-a, ?b, :c, a:b]\n", list("-a", "?b", ":c", "a:b")),
    INDICATORS_IN_BLOCK_PLAIN("- -]\n- ?}\n- :,", list("-]", "?}", ":,")),
    FLOW_KEY_ANY_LENGTH("{" + "k".repeat(2000) + ": v}", map("k".repeat(2000), "v")),
    FLOW_KEY_OVER_LINES("{ a\n  b\n  : c }", map("a b", "c")),
    LONG_IMPLICIT_KEY("k".repeat(1100) + ": v", refused("An implicit key can't be longer than 1024 characters; use '? ' before it at line 1, column 1")),
    LONG_EXPLICIT_KEY("? " + "k".repeat(1100) + "\n: v", map("k".repeat(1100), "v")),
    IMPLICIT_KEY_1024("k".repeat(1023) + ": v", map("k".repeat(1023), "v")),

    // More tags and directives.
    NON_SPECIFIC_ON_COLLECTION("! [a]", list("a")),
    NON_SPECIFIC_EMPTY("[!, ! a, !]", list("", "a", "")),
    SET_TAG("!!set {a}", refused("The tag !!set isn't one of YAML's core schema at line 1, column 1")),
    PRIMARY_HANDLE_REDEFINED("%TAG ! tag:example.com,2000:\n--- !foo 1",
        refused("The tag !<tag:example.com,2000:foo> isn't one of YAML's core schema at line 2, column 5")),
    SECONDARY_HANDLE_REDEFINED("%TAG !! tag:example.com:\n--- !!int 1", refused("The tag !<tag:example.com:int> isn't one of YAML's core schema at line 2, column 5")),
    PRIMARY_HANDLE_TWICE("%TAG ! a\n%TAG ! b\n---", refused("The tag handle ! is defined twice at line 2, column 1")),
    SECONDARY_HANDLE_TWICE("%TAG !! a\n%TAG !! b\n---", refused("The tag handle !! is defined twice at line 2, column 1")),
    WORD_CHARACTERS_IN_HANDLE("%TAG !0-9azAZ! tag:yaml.org,2002:\n--- !0-9azAZ!str 1", "1"),
    HANDLE_WITHOUT_NAME("%TAG !e! tag:yaml.org,2002:\n--- !e!", refused("The tag !e! needs a name after it at line 2, column 8")),
    HANDLE_NOT_WORD("%TAG !a.b! x\n---", refused("'!a.b!' isn't a tag handle ('!', '!!' or '!name!') at line 1, column 1")),
    HANDLE_THREE_BANGS("%TAG !!! x\n---", refused("'!!!' isn't a tag handle ('!', '!!' or '!name!') at line 1, column 1")),
    HANDLE_UNCLOSED("%TAG !a x\n---", refused("'!a' isn't a tag handle ('!', '!!' or '!name!') at line 1, column 1")),
    HANDLE_UNOPENED("%TAG a! x\n---", refused("'a!' isn't a tag handle ('!', '!!' or '!name!') at line 1, column 1")),
    URI_CHARACTERS("!<tag:yaml.org,2002:str#;/?:@&=+$_.~*'()!,[]> x", refused("The tag !!str#;/?:@&=+$_.~*'()!,[] isn't one of YAML's core schema at line 1, column 1")),
    PERCENT_SHORT("!a%4 b", refused("A '%' in a tag must be followed by two hexadecimal digits at line 1, column 3")),
    PERCENT_UPPER_AND_LOWER("!<tag:yaml.org,2002:%73%74%72> 1", "1"),
    PERCENT_NOT_HEX_HIGH("!a%G1 b", refused("A '%' in a tag must be followed by two hexadecimal digits at line 1, column 3")),
    QUOTE_AFTER_TAG("!\"a\"", refused("The tag ! needs a name after it at line 1, column 2")),
    YAML_VERSION_ONE_NUMBER("%YAML 1\n--- a", refused("The YAML directive needs one version, such as '%YAML 1.2' at line 1, column 1")),
    YAML_VERSION_LEADING_DOT("%YAML .1\n--- a", refused("The YAML directive needs one version, such as '%YAML 1.2' at line 1, column 1")),
    YAML_VERSION_TRAILING_DOT("%YAML 1.\n--- a", refused("The YAML directive needs one version, such as '%YAML 1.2' at line 1, column 1")),
    YAML_VERSION_LETTERS("%YAML 1.x\n--- a", refused("The YAML directive needs one version, such as '%YAML 1.2' at line 1, column 1")),
    YAML_VERSION_THREE_PARTS("%YAML 1.2.3\n--- a", refused("The YAML directive needs one version, such as '%YAML 1.2' at line 1, column 1")),
    YAML_VERSION_COMMENT("%YAML 1.2 # the version\n--- a", "a"),
    YAML_VERSION_NINES("%YAML 1.9\n--- a", "a"),

    // Block scalar headers and edges.
    TWO_CHOMPING_INDICATORS("|+-\n a", refused("Unexpected '-' in a block scalar's header at line 1, column 3")),
    TWO_INDENTATION_INDICATORS("|12\n a", refused("Unexpected '2' in a block scalar's header at line 1, column 3")),
    INDICATORS_EITHER_ORDER("- |-1\n  a\n- |1-\n  b\n- >9\n          c", list(" a", " b", " c")),
    HEADER_COMMENT("- | # literal\n  a\n- >\t# folded\n  b\n", list("a\n", "b\n")),
    BLOCK_SCALAR_ENDED_BY_MARKER("--- |\n  a\n--- |\nb\n...\n", refused("Expected one document, but a second one starts here at line 3, column 1")),
    FOLDED_TAB_LINE(">\n a\n \tb\n c\n", "a\n\tb\nc\n"),
    TAB_LINE_AFTER_BLOCK_SCALAR("a: |\n  x\n\t\nb: 1", refused("A tab can't be used for indentation at line 3, column 1")),
    BLOCK_SCALAR_LEADING_EMPTY_LINES("a: |\n\n  \n  x\n", map("a", "\n\nx\n")),

    // Quoted scalars.
    QUOTES_IN_DOUBLE("\"a''b\"", "a''b"),
    UNCLOSED_AFTER_SPACE("'a ", refused("The input ended inside a quoted scalar at line 1, column 1")),
    QUOTED_LINE_NOT_INDENTED("a: 'x\ny'", refused("A quoted scalar's lines must be indented more than its block at line 2, column 1")),
    ESCAPE_EDGES("\"\\U0010FFFF\\uD7FF\\uE000\\u00E9\\u00e9\"", "\uDBFF\uDFFF\uD7FF\uE000éé"),
    ESCAPE_LOW_SURROGATE("\"\\uDFFF\"", refused("An escape can't be a surrogate (U+DFFF) at line 1, column 2")),
    ESCAPE_SURROGATE_PAIR("\"a\\uD83D\\uDE00b\\ud83d\\ude00\"", "a😀b😀"),
    ESCAPE_SURROGATE_PAIR_BACKWARDS("\"\\uDE00\\uD83D\"", refused("An escape can't be a surrogate (U+DE00) at line 1, column 2")),
    ESCAPE_HIGH_SURROGATE_THEN_OTHER("\"\\uD83D\\u0041\"", refused("An escape can't be a surrogate (U+D83D) at line 1, column 2")),
    ESCAPE_HIGH_SURROGATE_THEN_TWO("\"\\uD83D\\uD83D\\uDE00\"", refused("An escape can't be a surrogate (U+D83D) at line 1, column 2")),
    ESCAPE_HIGH_SURROGATE_THEN_SHORT("\"\\uD83D\\uDE0\"", refused("An escape can't be a surrogate (U+D83D) at line 1, column 2")),
    ESCAPE_HIGH_SURROGATE_AT_END("\"\\uD83D\\", refused("An escape can't be a surrogate (U+D83D) at line 1, column 2")),
    ESCAPE_HIGH_SURROGATE_THEN_LONG_FORM("\"\\uD83D\\U0000DE00\"", refused("An escape can't be a surrogate (U+D83D) at line 1, column 2")),
    ESCAPE_NOT_HEX("\"\\x4G\"", refused("An escape needs 2 hexadecimal digits at line 1, column 2")),
    ESCAPE_COLON("\"\\x4:\"", refused("An escape needs 2 hexadecimal digits at line 1, column 2")),
    ESCAPE_SLASH("\"\\x/0\"", refused("An escape needs 2 hexadecimal digits at line 1, column 2")),
    TEXT_AFTER_QUOTED("\"a\" b", refused("Unexpected text after a quoted scalar or flow collection at line 1, column 5")),
    TEXT_AFTER_QUOTED_IN_FLOW("[\"a\" b]", refused("Unexpected text after a quoted scalar or flow collection at line 1, column 6")),

    // Numbers at the edges of their digits.
    NOT_NUMBERS("[0xG, 0x@, 1/2, 0o/, 0o;, 0x`, 0xg]", list("0xG", "0x@", "1/2", "0o/", "0o;", "0x`", "0xg")),
    HEX_AND_OCTAL_AT_LONG_EDGE("[0x7fffffffffffffff, 0o777777777777777777777, 0o1000000000000000000000, 0xFFFFFFFFFFFFFFF]",
        list(Long.MAX_VALUE, Long.MAX_VALUE, new BigInteger("9223372036854775808"), 1152921504606846975L)),

    // Documents.
    BLOCK_SEQUENCE_ON_DOCUMENT_START_LINE("--- - a", refused("A block sequence can't start on the line of '---' at line 1, column 5"));

    final String yaml;
    final @Nullable Object expected;

    Read(String yaml, @Nullable Object expected) {
      this.yaml = yaml;
      this.expected = expected;
    }
  }

  @ParameterizedTest
  @EnumSource
  void reads(Read c) {
    if (c.expected instanceof Refused r) {
      YamlException e = assertThrows(YamlException.class, () -> Yaml.read(c.yaml));
      assertEquals(r.message(), e.getMessage());
    } else {
      Object value = Yaml.read(c.yaml);
      Object expected = c.expected instanceof Marker ? null : c.expected;
      assertEquals(expected, value);
      assertEquals(String.valueOf(expected), String.valueOf(value), "order");
    }
  }

  @Test
  void aliasesAreTheSameObject() {
    Map<?, ?> m = asMap(Yaml.read("a: &x [1]\nb: *x"));
    assertSame(m.get("a"), m.get("b"));
  }

  @Test
  void resultsAreUnmodifiable() {
    Map<?, ?> m = asMap(Yaml.read("a: [1]"));
    assertThrows(UnsupportedOperationException.class, () -> m.clear());
    assertThrows(UnsupportedOperationException.class, () -> asList(m.get("a")).clear());
    assertThrows(UnsupportedOperationException.class, () -> Yaml.readAll("a").clear());
  }

  @Test
  void anchorsDontCrossDocuments() {
    assertEquals("The alias *a has no anchor before it at line 2, column 5",
        assertThrows(YamlException.class, () -> Yaml.readAll("&a 1\n--- *a")).getMessage());
  }

  @Test
  void readsEveryDocument() {
    assertEquals(list("a", map("b", 1L), null, list()), Yaml.readAll("a\n--- {b: 1}\n---\n...\n--- []\n"));
    assertEquals(list(), Yaml.readAll(""));
    assertEquals(list("a", null), Yaml.readAll("a\n---"));
    assertEquals(list("a"), Yaml.readAll("a\n..."));
    assertEquals(list("a", "b"), Yaml.readAll("a\n... # end\nb"));
    assertEquals(list("a ...x"), Yaml.readAll("a\n...x"));
    assertEquals(list("--", "..", "---x"), Yaml.readAll("[--, .., ---x]").get(0));
    assertEquals(list("a\n", "b\n"), Yaml.readAll("--- |\n  a\n--- |\nb\n...\n"));
    assertEquals("Nothing but a comment may follow '...' on its line at line 2, column 5",
        assertThrows(YamlException.class, () -> Yaml.readAll("a\n... x")).getMessage());
    assertEquals(list("a"), Yaml.readAll("a\n...\t# end"));
  }

  @Test
  void exceptionsSayWhere() {
    YamlException e = assertThrows(YamlException.class, () -> Yaml.read("a:\n  b: [c"));
    assertEquals("The input ended inside a flow collection", e.problem());
    assertEquals(2, e.line());
    assertEquals(8, e.column());
    // Lines end at CR, CR LF or LF, also for characters YAML can't contain.
    for (String nl : List.of("\n", "\r\n", "\r")) {
      YamlException bad = assertThrows(YamlException.class, () -> Yaml.read("a: 1" + nl + "b: x\u0001"));
      assertEquals("YAML can't contain the control character U+0001 at line 2, column 5", bad.getMessage());
    }
  }

  // ---- limits

  static final String LAUGHS = """
      a: &a [x, x, x, x, x, x, x, x, x, x]
      b: &b [*a, *a, *a, *a, *a, *a, *a, *a, *a, *a]
      c: &c [*b, *b, *b, *b, *b, *b, *b, *b, *b, *b]
      d: &d [*c, *c, *c, *c, *c, *c, *c, *c, *c, *c]
      e: &e [*d, *d, *d, *d, *d, *d, *d, *d, *d, *d]
      f: &f [*e, *e, *e, *e, *e, *e, *e, *e, *e, *e]
      g: &g [*f, *f, *f, *f, *f, *f, *f, *f, *f, *f]
      h: &h [*g, *g, *g, *g, *g, *g, *g, *g, *g, *g]
      i: &i [*h, *h, *h, *h, *h, *h, *h, *h, *h, *h]
      """;

  @Test
  void billionLaughsReadQuicklyWithoutALimit() {
    Map<?, ?> m = asMap(Yaml.read(LAUGHS));
    assertEquals(10, asList(m.get("i")).size());
  }

  @Test
  void limitsNodes() {
    YamlReader reader = YamlReader.builder().maxNodes(100_000).build();
    YamlException e = assertThrows(YamlException.class, () -> reader.read(LAUGHS));
    assertEquals("The document has more than the limit of 100000 nodes, counting each alias as its anchor's nodes at line 5, column 36", e.getMessage());
    // Exactly at the limit: a mapping, its key and its list of two.
    assertEquals(map("a", list(1L, 2L)), YamlReader.builder().maxNodes(5).build().read("a: [1, 2]"));
    assertThrows(YamlException.class, () -> YamlReader.builder().maxNodes(4).build().read("a: [1, 2]"));
    // An alias counts its anchor's nodes.
    assertEquals(list(list(1L), list(1L)), YamlReader.builder().maxNodes(5).build().read("[&a [1], *a]"));
    assertThrows(YamlException.class, () -> YamlReader.builder().maxNodes(4).build().read("[&a [1], *a]"));
    // Counted for each document.
    assertEquals(list(1L, 2L), YamlReader.builder().maxNodes(1).build().readAll("1\n--- 2"));
  }

  @Test
  void countsNodesPastALong() {
    // Twenty levels of ten aliases: 10^20 nodes, more than a long holds.
    StringBuilder b = new StringBuilder("l0: &l0 [x, x, x, x, x, x, x, x, x, x]\n");
    for (int i = 1; i <= 20; i++) {
      b.append("l").append(i).append(": &l").append(i).append(" [");
      for (int j = 0; j < 10; j++) {
        b.append(j == 0 ? "" : ", ").append("*l").append(i - 1);
      }
      b.append("]\n");
    }
    String yaml = b.toString();
    assertEquals(21, asMap(Yaml.read(yaml)).size());
    YamlException e = assertThrows(YamlException.class, () -> YamlReader.builder().maxNodes(Long.MAX_VALUE - 1).build().read(yaml));
    assertEquals("The document has more than the limit of 9223372036854775806 nodes, counting each alias as its anchor's nodes at line 19, column 54", e.getMessage());
  }

  @Test
  void limitsDepth() {
    String deep = "[".repeat(100) + "]".repeat(100);
    assertEquals(100, depth(Yaml.read(deep)));
    YamlException e = assertThrows(YamlException.class, () -> Yaml.read("[" + deep + "]"));
    assertEquals("Collections are nested deeper than the limit of 100 at line 1, column 101", e.getMessage());
    YamlReader shallow = YamlReader.builder().maxDepth(2).build();
    assertEquals(map("a", map("b", 1L)), shallow.read("a:\n  b: 1"));
    assertThrows(YamlException.class, () -> shallow.read("a:\n  b:\n    c: 1"));
    String veryDeep = "[".repeat(10_000) + "]".repeat(10_000);
    assertEquals(10_000, depth(YamlReader.builder().maxDepth(10_000).build().read(veryDeep)));
  }

  @Test
  void limitsDepthThroughAliases() {
    // No collection is written more than 4 deep, but each alias stands for
    // its anchor's collections: the value is 1 + 4 + 4 + 1 deep.
    String yaml = """
        - &a [[[[1]]]]
        - &b [[[[*a]]]]
        - [*b]
        """;
    assertEquals(10, depth(asList(Yaml.read(yaml)).get(2)) + 1);
    assertEquals(Yaml.read(yaml), YamlReader.builder().maxDepth(10).build().read(yaml));
    YamlException e = assertThrows(YamlException.class, () -> YamlReader.builder().maxDepth(9).build().read(yaml));
    assertEquals("The alias *b puts collections nested deeper than the limit of 9 at line 3, column 4", e.getMessage());
    // Without it, each line of a chain of anchors written 99 deep would
    // make the value another 98 deeper, past any limit.
    StringBuilder chain = new StringBuilder("- &l0 " + "[".repeat(99) + "]".repeat(99) + "\n");
    for (int i = 1; i <= 50; i++) {
      chain.append("- &l").append(i).append(' ').append("[".repeat(98)).append("*l").append(i - 1).append("]".repeat(98)).append('\n');
    }
    YamlException deep = assertThrows(YamlException.class, () -> Yaml.read(chain.toString()));
    assertEquals("The alias *l0 puts collections nested deeper than the limit of 100 at line 2, column 105", deep.getMessage());
  }

  static int depth(@Nullable Object v) {
    int d = 0;
    while (v instanceof List<?> l) {
      d++;
      v = l.isEmpty() ? null : l.get(0);
    }
    return d;
  }

  @Test
  void limitsNumberLength() {
    YamlReader reader = YamlReader.builder().maxNumberLength(5).build();
    assertEquals(list(12345L, -1234L, 1.234, "123456a"), reader.read("[12345, -1234, 1.234, 123456a]"));
    assertEquals("The number \"123456\" is longer than the limit of 5 characters at line 1, column 1",
        assertThrows(YamlException.class, () -> reader.read("123456")).getMessage());
    assertEquals("The number \"1.2345\" is longer than the limit of 5 characters at line 1, column 2",
        assertThrows(YamlException.class, () -> reader.read("[1.2345]")).getMessage());
    assertEquals("The number \"0x12345\" is longer than the limit of 5 characters at line 1, column 1",
        assertThrows(YamlException.class, () -> reader.read("!!int 0x12345")).getMessage());
    String digits = "9".repeat(100_000);
    assertEquals("The number \"9999999999999999999999999999999999999999...\" is longer than the limit of 5 characters at line 1, column 1",
        assertThrows(YamlException.class, () -> reader.read(digits)).getMessage());
  }

  @Test
  void ignoresUnknownTagsWhenAsked() {
    YamlReader reader = YamlReader.builder().unknownTags(YamlReader.UnknownTags.IGNORE).build();
    assertEquals(list("red", 1L, "1", list("a"), map("a", 1L), 5L), reader.read("[!color red, !x 1, !x '1', !set [a], !!omap {a: 1}, !!int 5]"));
    assertThrows(YamlException.class, () -> reader.read("!!int ten"));
  }

  @Test
  @SuppressWarnings("NullAway") // passes null on purpose
  void refusesBadLimits() {
    assertEquals("maxDepth must be 1 to 10000: 0", assertThrows(IllegalArgumentException.class, () -> YamlReader.builder().maxDepth(0)).getMessage());
    assertEquals("maxDepth must be 1 to 10000: 10001", assertThrows(IllegalArgumentException.class, () -> YamlReader.builder().maxDepth(10_001)).getMessage());
    assertEquals("maxNodes 0 is under 1", assertThrows(IllegalArgumentException.class, () -> YamlReader.builder().maxNodes(0)).getMessage());
    assertEquals("maxNumberLength 0 is under 1", assertThrows(IllegalArgumentException.class, () -> YamlReader.builder().maxNumberLength(0)).getMessage());
    assertThrows(NullPointerException.class, () -> YamlReader.builder().unknownTags(null));
    YamlReader.builder().maxDepth(1).maxDepth(10_000).maxNodes(1).maxNumberLength(1);
  }

  // ---- front matter

  @Test
  void readsFrontMatter() {
    assertEquals(new YamlFrontMatter(map("title", "Hi", "tags", list("a", "b")), "# Hi\n"),
        Yaml.readFrontMatter("---\ntitle: Hi\ntags: [a, b]\n---\n# Hi\n"));
    assertEquals(new YamlFrontMatter(map("a", 1L), "body"), Yaml.readFrontMatter("---\r\na: 1\r\n...\r\nbody"));
    assertEquals(new YamlFrontMatter(map("a", 1L), ""), Yaml.readFrontMatter("\uFEFF--- \na: 1\n---  "));
    assertEquals(new YamlFrontMatter(map(), "after"), Yaml.readFrontMatter("---\n---\nafter"));
    assertEquals(new YamlFrontMatter(map(), "after"), Yaml.readFrontMatter("---\n# nothing\n---\nafter"));
    assertEquals(new YamlFrontMatter(map("a", 1L), "body"), Yaml.readFrontMatter("---\ra: 1\r---\rbody"));
    assertEquals(new YamlFrontMatter(map("a", 1L), "body"), Yaml.readFrontMatter("---\t\na: 1\n---\t \nbody"));
  }

  @Test
  void textWithoutFrontMatterIsAllBody() {
    for (String text : List.of("", "# Title\n", "--- a\n---\n", "----\na: 1\n---\n", "text\n---\na: 1\n---\n")) {
      assertEquals(new YamlFrontMatter(map(), text), Yaml.readFrontMatter(text));
    }
  }

  @Test
  void refusesBadFrontMatter() {
    assertEquals("The front matter has no line of '---' or '...' to end it at line 1, column 1",
        assertThrows(YamlException.class, () -> Yaml.readFrontMatter("---\na: 1\n")).getMessage());
    assertEquals("The input ended inside a flow collection at line 3, column 1",
        assertThrows(YamlException.class, () -> Yaml.readFrontMatter("---\na: [\n---\n")).getMessage());
    assertEquals("Front matter must be a mapping at line 2, column 1",
        assertThrows(YamlException.class, () -> Yaml.readFrontMatter("---\n- a\n---\n")).getMessage());
    // Lines are counted from the file's first line.
    assertEquals("The key \"a\" is in this mapping twice at line 3, column 1",
        assertThrows(YamlException.class, () -> Yaml.readFrontMatter("---\na: 1\na: 2\n---\n")).getMessage());
    assertEquals("The key \"a\" is in this mapping twice at line 4, column 1",
        assertThrows(YamlException.class, () -> YamlReader.builder().build().readFrontMatter("---\nb: 1\na: 1\na: 2\n---\n")).getMessage());
  }
}
