package com.snaphop.yaml;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Turns YAML text into tokens. The design is the one libyaml and PyYAML use
/// (an indentation stack, and "simple keys" remembered until a `:` shows
/// they were keys), with YAML 1.2's rules where they differ: tabs, comments,
/// plain scalars in flow collections, and the places a block collection may
/// not start.
final class Scanner {

  enum Kind {
    STREAM_START,
    STREAM_END,
    DIRECTIVE,
    DOCUMENT_START,
    DOCUMENT_END,
    BLOCK_SEQUENCE_START,
    BLOCK_MAPPING_START,
    BLOCK_END,
    FLOW_SEQUENCE_START,
    FLOW_SEQUENCE_END,
    FLOW_MAPPING_START,
    FLOW_MAPPING_END,
    BLOCK_ENTRY,
    FLOW_ENTRY,
    KEY,
    VALUE,
    ALIAS,
    ANCHOR,
    TAG,
    SCALAR;
  }

  static final char PLAIN = ':';

  /// A token. `value` is a scalar's text, an anchor's or alias's name, a
  /// tag's suffix or a directive's name.
  static final class Token {
    final Kind kind;
    final int line;
    final int column;
    String value = "";
    @Nullable String handle;
    char style;
    List<String> params = List.of();

    Token(Kind kind, int line, int column) {
      this.kind = kind;
      this.line = line;
      this.column = column;
    }

    String describe() {
      return switch (kind) {
        case STREAM_START -> "the start";
        case STREAM_END -> "the end of the input";
        case DIRECTIVE -> "a directive";
        case DOCUMENT_START -> "'---'";
        case DOCUMENT_END -> "'...'";
        case BLOCK_SEQUENCE_START, BLOCK_ENTRY -> "'-'";
        case BLOCK_MAPPING_START -> "a key";
        case BLOCK_END -> "less indentation";
        case FLOW_SEQUENCE_START -> "'['";
        case FLOW_SEQUENCE_END -> "']'";
        case FLOW_MAPPING_START -> "'{'";
        case FLOW_MAPPING_END -> "'}'";
        case FLOW_ENTRY -> "','";
        case KEY -> "a key";
        case VALUE -> "':'";
        case ALIAS -> "an alias";
        case ANCHOR -> "an anchor";
        case TAG -> "a tag";
        case SCALAR -> "a scalar";
      };
    }
  }

  private static final class SimpleKey {
    final int tokenNumber;
    final boolean required;
    final int index;
    final int line;
    final int column;
    final boolean tabBefore;
    final int flowLevel;

    SimpleKey(int tokenNumber, boolean required, int index, int line, int column, boolean tabBefore, int flowLevelNow) {
      this.tokenNumber = tokenNumber;
      this.required = required;
      this.index = index;
      this.line = line;
      this.column = column;
      this.tabBefore = tabBefore;
      this.flowLevel = flowLevelNow;
    }
  }

  private final String s;
  private final int n;
  private final int lineOffset;
  private int pos;
  private int line;
  private int column;

  private final ArrayList<Token> tokens = new ArrayList<>();
  private int tokensTaken;
  private boolean done;
  private int flowLevel;
  private int indent = -1;
  private final ArrayDeque<Integer> indents = new ArrayDeque<>();
  private boolean allowSimpleKey = true;
  private final Map<Integer, SimpleKey> possibleSimpleKeys = new HashMap<>();
  /// Where the last quoted scalar or flow collection ended, on which line:
  /// a `:` right after one is a value indicator even without a space.
  private boolean lastJsonLike;
  /// Whether a tab was in the white space just before the current token.
  private boolean tabBefore;
  /// For each flow level from 1, whether its collection is a mapping: a
  /// key in a flow mapping may span lines, one in a flow sequence may not.
  private final java.util.BitSet flowMappings = new java.util.BitSet();
  private int documentStartLine = -1;

  Scanner(String s, int lineOffset) {
    this.s = s;
    this.n = s.length();
    this.lineOffset = lineOffset;
    checkCharacters();
    tokens.add(new Token(Kind.STREAM_START, 0, 0));
  }

  // ---- the token queue

  Token peekToken() {
    while (needMoreTokens()) {
      fetchMoreTokens();
    }
    return tokens.get(0);
  }

  boolean check(Kind kind) {
    return peekToken().kind == kind;
  }

  Token next() {
    Token t = peekToken();
    tokens.remove(0);
    tokensTaken++;
    return t;
  }

  private boolean needMoreTokens() {
    if (done) {
      return false;
    }
    if (tokens.isEmpty()) {
      return true;
    }
    stalePossibleSimpleKeys();
    return nextPossibleSimpleKey() == tokensTaken;
  }

  private int nextPossibleSimpleKey() {
    int min = -1;
    for (SimpleKey k : possibleSimpleKeys.values()) {
      if (min < 0 || k.tokenNumber < min) {
        min = k.tokenNumber;
      }
    }
    return min;
  }

  YamlException error(String problem, int atLine, int atColumn) {
    return new YamlException(problem, atLine + 1 + lineOffset, atColumn + 1);
  }

  YamlException error(String problem) {
    return error(problem, line, column);
  }

  YamlException error(String problem, Token at) {
    return error(problem, at.line, at.column);
  }

  // ---- characters

  private void checkCharacters() {
    int l = 0;
    int c = 0;
    for (int i = 0; i < n; i++) {
      char ch = s.charAt(i);
      if (ch == '\n' || ch == '\r') {
        if (ch == '\r' && i + 1 < n && s.charAt(i + 1) == '\n') {
          i++;
        }
        l++;
        c = 0;
        continue;
      }
      if ((ch < 0x20 && ch != '\t') || ch == 0xFFFE || ch == 0xFFFF) {
        throw error("YAML can't contain the " + (ch < 0x20 ? "control character " : "noncharacter ") + codePoint(ch), l, c);
      }
      if (Character.isHighSurrogate(ch)) {
        if (i + 1 < n && Character.isLowSurrogate(s.charAt(i + 1))) {
          i++;
        } else {
          throw error("A lone surrogate " + codePoint(ch) + " isn't a character", l, c);
        }
      } else if (Character.isLowSurrogate(ch)) {
        throw error("A lone surrogate " + codePoint(ch) + " isn't a character", l, c);
      }
      c++;
    }
  }

  static String codePoint(int cp) {
    return String.format("U+%04X", cp);
  }

  private char peek() {
    return pos < n ? s.charAt(pos) : '\0';
  }

  private char peek(int k) {
    int i = pos + k;
    return i < n ? s.charAt(i) : '\0';
  }

  private void forward() {
    char ch = s.charAt(pos++);
    if (ch == '\n' || (ch == '\r' && peek() != '\n')) {
      line++;
      column = 0;
    } else {
      column++;
    }
  }

  private void forward(int k) {
    for (int i = 0; i < k; i++) {
      forward();
    }
  }

  private static boolean isBreak(char c) {
    return c == '\n' || c == '\r';
  }

  private static boolean isWhite(char c) {
    return c == ' ' || c == '\t';
  }

  private static boolean isBlankOrEnd(char c) {
    return c == ' ' || c == '\t' || c == '\n' || c == '\r' || c == '\0';
  }

  private boolean atEnd() {
    return pos >= n;
  }

  private boolean blankOrEnd(int k) {
    return pos + k >= n || isBlankOrEnd(s.charAt(pos + k));
  }

  private static boolean isFlowIndicator(char c) {
    return c == ',' || c == '[' || c == ']' || c == '{' || c == '}';
  }

  /// A line break, normalized to `\n`, or "" at the end.
  private String scanLineBreak() {
    char c = peek();
    if (c == '\r') {
      forward(peek(1) == '\n' ? 2 : 1);
      return "\n";
    }
    if (c == '\n') {
      forward();
      return "\n";
    }
    return "";
  }

  private boolean atDocumentMarker() {
    return column == 0
        && pos + 3 <= n
        && (s.startsWith("---", pos) || s.startsWith("...", pos))
        && blankOrEnd(3);
  }

  // ---- fetching tokens

  private void fetchMoreTokens() {
    scanToNextToken();
    stalePossibleSimpleKeys();
    unwindIndent(column);
    if (flowLevel > 0 && !atEnd() && firstOnLine() && lineIndent() <= indent) {
      throw error("Flow content must be indented more than the block it is in");
    }
    jsonLike = lastJsonLike;
    lastJsonLike = false;
    char ch = peek();
    if (atEnd()) {
      fetchStreamEnd();
      return;
    }
    if (column == 0) {
      if (ch == '%') {
        fetchDirective();
        return;
      }
      if (atDocumentMarker()) {
        if (flowLevel > 0) {
          throw error("A document marker can't be inside a flow collection");
        }
        fetchDocumentIndicator(ch == '-' ? Kind.DOCUMENT_START : Kind.DOCUMENT_END);
        return;
      }
    }
    switch (ch) {
      case '[' -> fetchFlowCollectionStart(Kind.FLOW_SEQUENCE_START);
      case '{' -> fetchFlowCollectionStart(Kind.FLOW_MAPPING_START);
      case ']' -> fetchFlowCollectionEnd(Kind.FLOW_SEQUENCE_END);
      case '}' -> fetchFlowCollectionEnd(Kind.FLOW_MAPPING_END);
      case ',' -> fetchFlowEntry();
      case '*' -> fetchAnchor(Kind.ALIAS);
      case '&' -> fetchAnchor(Kind.ANCHOR);
      case '!' -> fetchTag();
      case '\'' -> fetchFlowScalar('\'');
      case '"' -> fetchFlowScalar('"');
      default -> fetchOther(ch);
    }
  }

  private void fetchOther(char ch) {
    if (ch == '-' && blankOrEnd(1)) {
      fetchBlockEntry();
    } else if (ch == '?' && (blankOrEnd(1) || (flowLevel > 0 && isFlowIndicator(peek(1))))) {
      fetchKey();
    } else if (ch == ':' && checkValue()) {
      fetchValue();
    } else if ((ch == '|' || ch == '>') && flowLevel == 0) {
      fetchBlockScalar(ch);
    } else if (checkPlain(ch)) {
      fetchPlain();
    } else if (ch == '-') {
      throw error("'-' can't be a plain scalar on its own in a flow collection; quote it");
    } else if (ch == '#') {
      throw error("A comment needs a space before its '#'");
    } else if (ch == '@' || ch == '`') {
      throw error("'" + ch + "' is reserved and can't start a plain scalar");
    } else if (ch == '%') {
      throw error("'%' can't start a plain scalar; quote it");
    } else if (ch == '|' || ch == '>') {
      throw error("A block scalar ('" + ch + "') can't be inside a flow collection");
    } else {
      throw error("'" + ch + "' can't start a token here");
    }
  }

  /// Whether the token before this one was a quoted scalar or a flow
  /// collection, after which `:` is a value indicator even without a space.
  private boolean jsonLike;

  /// The spaces at the start of the current line, before any tab.
  private int lineIndent() {
    int start = pos;
    while (start > 0 && !isBreak(s.charAt(start - 1))) {
      start--;
    }
    int spaces = 0;
    while (start + spaces < n && s.charAt(start + spaces) == ' ') {
      spaces++;
    }
    return spaces;
  }

  private boolean firstOnLine() {
    for (int i = pos - 1; i >= 0; i--) {
      char c = s.charAt(i);
      if (isBreak(c)) {
        return true;
      }
      if (!isWhite(c)) {
        return false;
      }
    }
    return true;
  }

  private boolean checkValue() {
    if (blankOrEnd(1)) {
      return true;
    }
    if (flowLevel > 0) {
      return isFlowIndicator(peek(1)) || jsonLike;
    }
    return false;
  }

  private boolean checkPlain(char ch) {
    return switch (ch) {
      case '-', '?', ':' -> !isBlankOrEnd(peek(1)) && !(flowLevel > 0 && isFlowIndicator(peek(1)));
      case ',', '[', ']', '{', '}', '#', '&', '*', '!', '|', '>', '\'', '"', '%', '@', '`' -> false;
      default -> true;
    };
  }

  private void scanToNextToken() {
    if (pos == 0 && peek() == '\uFEFF') {
      forward();
    }
    while (true) {
      while (peek() == ' ' || peek() == '\t') {
        forward();
      }
      char ch = peek();
      if (ch == '#' && (pos == 0 || isBlankOrEnd(s.charAt(pos - 1)))) {
        while (!isBreak(peek()) && !atEnd()) {
          forward();
        }
        ch = peek();
      }
      if (isBreak(ch)) {
        scanLineBreak();
        if (flowLevel == 0) {
          allowSimpleKey = true;
        }
        continue;
      }
      tabBefore = tabJustBefore();
      return;
    }
  }

  /// Whether the white space just before the current position, on its line,
  /// has a tab.
  private boolean tabJustBefore() {
    for (int i = pos - 1; i >= 0 && isWhite(s.charAt(i)); i--) {
      if (s.charAt(i) == '\t') {
        return true;
      }
    }
    return false;
  }

  /// Block structure (an entry, a key, a new collection) can't come after a
  /// tab: indentation and the space after `-`, `?` and `:` are spaces.
  private void checkNoTabBefore(boolean tab, int atLine, int atColumn) {
    if (tab) {
      throw error("A tab can't be used for indentation, nor before a block collection's entry", atLine, atColumn);
    }
  }

  // ---- simple keys

  private void stalePossibleSimpleKeys() {
    if (possibleSimpleKeys.isEmpty()) {
      return;
    }
    var it = possibleSimpleKeys.values().iterator();
    while (it.hasNext()) {
      SimpleKey key = it.next();
      if (flowMappings.get(key.flowLevel)) {
        // A key in a flow mapping may span lines, and be of any length.
        continue;
      }
      if (key.line != line || pos - key.index > 1024) {
        if (key.required) {
          throw error("Expected ':' after this key, on the same line", key.line, key.column);
        }
        if (key.line == line) {
          tooLongKeyLine = key.line;
          tooLongKeyColumn = key.column;
        }
        it.remove();
      }
    }
  }

  /// Where the last key too long to be an implicit key started, for the message.
  private int tooLongKeyLine = -1;
  private int tooLongKeyColumn;

  private void savePossibleSimpleKey() {
    boolean required = flowLevel == 0 && indent == column;
    if (allowSimpleKey) {
      removePossibleSimpleKey();
      possibleSimpleKeys.put(flowLevel, new SimpleKey(tokensTaken + tokens.size(), required, pos, line, column, tabBefore, flowLevel));
    }
  }

  private void removePossibleSimpleKey() {
    SimpleKey key = possibleSimpleKeys.remove(flowLevel);
    if (key != null && key.required) {
      throw error("Expected ':' after this key", key.line, key.column);
    }
  }

  // ---- indentation

  private void unwindIndent(int col) {
    if (flowLevel > 0) {
      return;
    }
    while (indent > col) {
      indent = indents.pop();
      tokens.add(new Token(Kind.BLOCK_END, line, column));
    }
  }

  private boolean addIndent(int col) {
    if (indent < col) {
      indents.push(indent);
      indent = col;
      return true;
    }
    return false;
  }

  // ---- the tokens

  private Token token(Kind kind) {
    return new Token(kind, line, column);
  }

  private void fetchStreamEnd() {
    if (flowLevel > 0) {
      throw error("The input ended inside a flow collection");
    }
    unwindIndent(-1);
    removePossibleSimpleKey();
    allowSimpleKey = false;
    possibleSimpleKeys.clear();
    tokens.add(token(Kind.STREAM_END));
    done = true;
  }

  private void fetchDirective() {
    unwindIndent(-1);
    removePossibleSimpleKey();
    allowSimpleKey = false;
    tokens.add(scanDirective());
  }

  private void fetchDocumentIndicator(Kind kind) {
    unwindIndent(-1);
    removePossibleSimpleKey();
    allowSimpleKey = false;
    Token t = token(kind);
    forward(3);
    tokens.add(t);
    if (kind == Kind.DOCUMENT_START) {
      documentStartLine = t.line;
    } else {
      char c = peek();
      if (!isBreak(c) && !atEnd()) {
        skipWhite();
        if (!isBreak(peek()) && !atEnd() && peek() != '#') {
          throw error("Nothing but a comment may follow '...' on its line");
        }
      }
    }
  }

  private void skipWhite() {
    while (isWhite(peek())) {
      forward();
    }
  }

  private void fetchFlowCollectionStart(Kind kind) {
    savePossibleSimpleKey();
    flowLevel++;
    flowMappings.set(flowLevel, kind == Kind.FLOW_MAPPING_START);
    allowSimpleKey = true;
    Token t = token(kind);
    forward();
    tokens.add(t);
  }

  private void fetchFlowCollectionEnd(Kind kind) {
    removePossibleSimpleKey();
    if (flowLevel == 0) {
      throw error("'" + peek() + "' closes nothing");
    }
    flowLevel--;
    allowSimpleKey = false;
    Token t = token(kind);
    forward();
    tokens.add(t);
    lastJsonLike = true;
    afterFlowNode();
  }

  /// What may follow a quoted scalar or a flow collection on its line.
  private void afterFlowNode() {
    int save = pos;
    int saveLine = line;
    int saveColumn = column;
    skipWhite();
    char c = peek();
    boolean ok = atEnd() || isBreak(c) || c == ':' || c == ',' || c == ']' || c == '}' || (c == '#' && pos > save);
    if (!ok) {
      throw error("Unexpected text after a quoted scalar or flow collection");
    }
    pos = save;
    line = saveLine;
    column = saveColumn;
  }

  private void fetchFlowEntry() {
    allowSimpleKey = true;
    removePossibleSimpleKey();
    Token t = token(Kind.FLOW_ENTRY);
    forward();
    tokens.add(t);
  }

  private void fetchBlockEntry() {
    if (flowLevel == 0) {
      if (!allowSimpleKey) {
        throw error(line == documentStartLine
            ? "A block sequence can't start on the line of '---'"
            : "A block sequence can't start in the middle of a line; begin it on the next line");
      }
      checkNoTabBefore(tabBefore, line, column);
      if (addIndent(column)) {
        tokens.add(token(Kind.BLOCK_SEQUENCE_START));
      }
    } else {
      throw error("A block sequence entry ('- ') can't be inside a flow collection");
    }
    allowSimpleKey = true;
    removePossibleSimpleKey();
    Token t = token(Kind.BLOCK_ENTRY);
    forward();
    tokens.add(t);
  }

  private void fetchKey() {
    if (flowLevel == 0) {
      if (!allowSimpleKey) {
        throw error("An explicit key ('?') isn't allowed here");
      }
      checkNoTabBefore(tabBefore, line, column);
      if (addIndent(column)) {
        tokens.add(token(Kind.BLOCK_MAPPING_START));
      }
    }
    allowSimpleKey = flowLevel == 0;
    removePossibleSimpleKey();
    Token t = token(Kind.KEY);
    forward();
    tokens.add(t);
  }

  private void fetchValue() {
    SimpleKey key = possibleSimpleKeys.remove(flowLevel);
    if (key != null) {
      int at = key.tokenNumber - tokensTaken;
      tokens.add(at, new Token(Kind.KEY, key.line, key.column));
      if (flowLevel == 0) {
        checkNoTabBefore(key.tabBefore, key.line, key.column);
      }
      if (flowLevel == 0 && addIndent(key.column)) {
        tokens.add(at, new Token(Kind.BLOCK_MAPPING_START, key.line, key.column));
      }
      allowSimpleKey = false;
    } else {
      if (flowLevel == 0) {
        if (!allowSimpleKey) {
          if (line == tooLongKeyLine) {
            throw error("An implicit key can't be longer than 1024 characters; use '? ' before it", tooLongKeyLine, tooLongKeyColumn);
          }
          throw error(line == documentStartLine
              ? "A block mapping can't start on the line of '---'"
              : "A block mapping can't start in the middle of a line; quote the scalar if the ':' is part of it");
        }
        if (addIndent(column)) {
          tokens.add(token(Kind.BLOCK_MAPPING_START));
        }
      }
      allowSimpleKey = flowLevel == 0;
      removePossibleSimpleKey();
    }
    Token t = token(Kind.VALUE);
    forward();
    tokens.add(t);
  }

  private void fetchAnchor(Kind kind) {
    savePossibleSimpleKey();
    allowSimpleKey = false;
    Token t = token(kind);
    forward();
    int start = pos;
    while (!isBlankOrEnd(peek()) && !isFlowIndicator(peek())) {
      forward();
    }
    if (pos == start) {
      throw error((kind == Kind.ALIAS ? "An alias" : "An anchor") + " needs a name after '" + (kind == Kind.ALIAS ? '*' : '&') + "'");
    }
    t.value = s.substring(start, pos);
    tokens.add(t);
  }

  private void fetchTag() {
    savePossibleSimpleKey();
    allowSimpleKey = false;
    Token t = token(Kind.TAG);
    forward();
    if (peek() == '<') {
      forward();
      t.handle = null;
      t.value = scanUri(true);
      if (t.value.isEmpty()) {
        throw error("A verbatim tag ('!<...>') can't be empty");
      }
      if (peek() != '>') {
        throw error("A verbatim tag needs a '>' to end it");
      }
      forward();
    } else if (isBlankOrEnd(peek()) || (flowLevel > 0 && isFlowIndicator(peek()))) {
      t.handle = null;
      t.value = "!";
    } else {
      int k = 0;
      while (isWordChar(peek(k))) {
        k++;
      }
      if (peek(k) == '!') {
        t.handle = s.substring(pos - 1, pos + k + 1);
        forward(k + 1);
      } else {
        t.handle = "!";
      }
      t.value = scanUri(false);
      if (t.value.isEmpty()) {
        throw error("The tag " + t.handle + " needs a name after it");
      }
    }
    char c = peek();
    if (!isBlankOrEnd(c) && !(flowLevel > 0 && isFlowIndicator(c))) {
      throw error("A tag must be followed by a space");
    }
    tokens.add(t);
  }

  private static int hex(char c) {
    return c >= '0' && c <= '9' ? c - '0' : c >= 'a' && c <= 'f' ? c - 'a' + 10 : c >= 'A' && c <= 'F' ? c - 'A' + 10 : -1;
  }

  private static boolean isWordChar(char c) {
    return (c >= '0' && c <= '9') || (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '-';
  }

  /// URI characters, with `%XX` escapes decoded as UTF-8. Outside a verbatim
  /// tag, `!` and the flow indicators end it.
  private String scanUri(boolean verbatim) {
    StringBuilder out = new StringBuilder();
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    while (true) {
      char c = peek();
      if (c == '%') {
        int hi = hex(peek(1));
        int lo = hex(peek(2));
        if (hi < 0 || lo < 0) {
          throw error("A '%' in a tag must be followed by two hexadecimal digits");
        }
        bytes.write(hi * 16 + lo);
        forward(3);
        continue;
      }
      if (bytes.size() > 0) {
        out.append(utf8(bytes.toByteArray()));
        bytes.reset();
      }
      boolean uri = isWordChar(c) || "#;/?:@&=+$_.~*'()".indexOf(c) >= 0;
      boolean more = verbatim ? uri || c == '!' || isFlowIndicator(c) : uri;
      if (!more) {
        return out.toString();
      }
      out.append(c);
      forward();
    }
  }

  private String utf8(byte[] b) {
    try {
      return StandardCharsets.UTF_8.newDecoder()
          .onMalformedInput(CodingErrorAction.REPORT)
          .onUnmappableCharacter(CodingErrorAction.REPORT)
          .decode(ByteBuffer.wrap(b))
          .toString();
    } catch (CharacterCodingException e) {
      throw error("A tag's '%' escapes aren't UTF-8");
    }
  }

  // ---- directives

  private Token scanDirective() {
    Token t = token(Kind.DIRECTIVE);
    forward();
    int start = pos;
    while (!isBlankOrEnd(peek())) {
      forward();
    }
    t.value = s.substring(start, pos);
    if (t.value.isEmpty()) {
      throw error("A directive needs a name after '%'");
    }
    List<String> params = new ArrayList<>();
    while (true) {
      skipWhite();
      char c = peek();
      if (atEnd() || isBreak(c) || c == '#') {
        break;
      }
      int p = pos;
      while (!isBlankOrEnd(peek())) {
        forward();
      }
      params.add(s.substring(p, pos));
    }
    t.params = List.copyOf(params);
    if (t.value.equals("YAML")) {
      if (params.size() != 1 || !isVersion(params.get(0))) {
        throw error("The YAML directive needs one version, such as '%YAML 1.2'", t);
      }
    } else if (t.value.equals("TAG")) {
      if (params.size() != 2) {
        throw error("The TAG directive needs a handle and a prefix", t);
      }
      String h = params.get(0);
      if (!isTagHandle(h)) {
        throw error("'" + h + "' isn't a tag handle ('!', '!!' or '!name!')", t);
      }
    }
    scanLineBreak();
    return t;
  }

  private static boolean isVersion(String v) {
    int dot = v.indexOf('.');
    if (dot <= 0 || dot == v.length() - 1) {
      return false;
    }
    for (int i = 0; i < v.length(); i++) {
      char c = v.charAt(i);
      if (i != dot && (c < '0' || c > '9')) {
        return false;
      }
    }
    return true;
  }

  private static boolean isTagHandle(String h) {
    if (h.equals("!") || h.equals("!!")) {
      return true;
    }
    if (h.length() < 3 || h.charAt(0) != '!' || h.charAt(h.length() - 1) != '!') {
      return false;
    }
    for (int i = 1; i < h.length() - 1; i++) {
      if (!isWordChar(h.charAt(i))) {
        return false;
      }
    }
    return true;
  }

  // ---- block scalars

  private void fetchBlockScalar(char style) {
    allowSimpleKey = true;
    removePossibleSimpleKey();
    tokens.add(scanBlockScalar(style));
  }

  private Token scanBlockScalar(char style) {
    Token t = token(Kind.SCALAR);
    t.style = style;
    blockHeaderLine = line;
    forward();
    // The header: chomping and indentation indicators, in either order.
    int chomping = 0; // -1 strip, 0 clip, +1 keep
    int increment = 0;
    for (int i = 0; i < 2; i++) {
      char c = peek();
      if ((c == '+' || c == '-') && chomping == 0) {
        chomping = c == '+' ? 1 : -1;
        forward();
      } else if (c >= '1' && c <= '9' && increment == 0) {
        increment = c - '0';
        forward();
      } else if (c == '0') {
        throw error("A block scalar's indentation indicator is from 1 to 9");
      }
    }
    char c = peek();
    if (!isBlankOrEnd(c)) {
      throw error("Unexpected '" + c + "' in a block scalar's header");
    }
    skipWhite();
    if (peek() == '#') {
      while (!isBreak(peek()) && !atEnd()) {
        forward();
      }
    }
    if (!isBreak(peek()) && !atEnd()) {
      throw error("Unexpected text after a block scalar's header");
    }
    scanLineBreak();

    int minIndent = indent + 1;
    int blockIndent;
    StringBuilder breaks = new StringBuilder();
    if (increment == 0) {
      // Detected from the first line that isn't empty. Empty lines before it
      // may not have more spaces than it.
      int maxIndent = 0;
      int maxIndentLine = -1;
      while (true) {
        while (peek() == ' ') {
          forward();
        }
        if (!isBreak(peek())) {
          break;
        }
        if (column > maxIndent) {
          maxIndent = column;
          maxIndentLine = line;
        }
        breaks.append(scanLineBreak());
      }
      if (atEnd() && column > 0 && line != blockHeaderLine) {
        // A last line of spaces with no line break is still an empty line.
        breaks.append('\n');
      }
      if (atEnd() || column < minIndent) {
        blockIndent = Math.max(minIndent, 0);
      } else {
        blockIndent = column;
        if (maxIndent > blockIndent) {
          throw error("A block scalar's leading empty line has more spaces than its first line", maxIndentLine, 0);
        }
      }
    } else {
      // At the top level the spec's indentation is -1, but libyaml, PyYAML
      // and SnakeYAML count from 0, and their emitters write "|2" for a
      // string that starts with a space: content at column 2. So does this.
      blockIndent = Math.max(indent, 0) + increment;
      scanBlockScalarBreaks(blockIndent, breaks);
    }

    StringBuilder text = new StringBuilder();
    String lineBreak = "";
    while (column == blockIndent && !atEnd() && !atDocumentMarker()) {
      text.append(breaks);
      breaks.setLength(0);
      boolean leadingNonSpace = !isWhite(peek());
      int start = pos;
      while (!isBreak(peek()) && !atEnd()) {
        forward();
      }
      text.append(s, start, pos);
      lineBreak = scanLineBreak();
      if (lineBreak.isEmpty() && s.substring(start, pos).isBlank()) {
        // A last line of white space with no line break ends as if it had one.
        lineBreak = "\n";
      }
      scanBlockScalarBreaks(blockIndent, breaks);
      if (column == blockIndent && !atEnd() && !atDocumentMarker()) {
        if (style == '>' && lineBreak.equals("\n") && leadingNonSpace && !isWhite(peek())) {
          if (breaks.isEmpty()) {
            text.append(' ');
          }
        } else {
          text.append(lineBreak);
        }
      } else {
        break;
      }
    }
    // Lines after a block scalar that are only white space must not hold a
    // tab where its indentation would be.
    int k = pos;
    while (k < n && isWhite(s.charAt(k))) {
      k++;
    }
    if ((k == n || isBreak(s.charAt(k))) && s.substring(pos, k).indexOf('\t') >= 0 && !atEnd()) {
      throw error("A tab can't be used for indentation");
    }
    if (chomping >= 0) {
      text.append(lineBreak);
    }
    if (chomping > 0) {
      text.append(breaks);
    }
    t.value = text.toString();
    return t;
  }

  private void scanBlockScalarBreaks(int blockIndent, StringBuilder breaks) {
    while (column < blockIndent && peek() == ' ') {
      forward();
    }
    while (isBreak(peek()) && !atDocumentMarker()) {
      breaks.append(scanLineBreak());
      while (column < blockIndent && peek() == ' ') {
        forward();
      }
    }
    if (atEnd() && column > 0 && line != blockHeaderLine) {
      // A last line of spaces with no line break is still an empty line.
      breaks.append('\n');
    }
  }

  private int blockHeaderLine;

  // ---- quoted scalars

  private void fetchFlowScalar(char quote) {
    savePossibleSimpleKey();
    allowSimpleKey = false;
    Token t = scanFlowScalar(quote);
    tokens.add(t);
    lastJsonLike = true;
    afterFlowNode();
  }

  private Token scanFlowScalar(char quote) {
    Token t = token(Kind.SCALAR);
    t.style = quote;
    boolean dbl = quote == '"';
    StringBuilder text = new StringBuilder();
    forward();
    while (true) {
      // Non-space characters.
      while (true) {
        char c = peek();
        if (atEnd()) {
          throw error("The input ended inside a quoted scalar", t);
        }
        if (!dbl && c == '\'' && peek(1) == '\'') {
          text.append('\'');
          forward(2);
        } else if (c == quote) {
          forward();
          t.value = text.toString();
          return t;
        } else if (dbl && c == '\\') {
          if (pos + 1 >= n) {
            throw error("The input ended inside a quoted scalar", t);
          }
          char e = peek(1);
          if (isBreak(e)) {
            forward();
            scanLineBreak();
            scanFlowScalarBreaks(text);
          } else {
            int escapeLine = line;
            int escapeColumn = column;
            forward(2);
            scanEscape(e, text, escapeLine, escapeColumn);
          }
        } else if (isWhite(c) || isBreak(c)) {
          break;
        } else {
          text.append(c);
          forward();
        }
      }
      // Spaces and line breaks.
      int start = pos;
      while (isWhite(peek())) {
        forward();
      }
      if (atEnd()) {
        throw error("The input ended inside a quoted scalar", t);
      }
      if (isBreak(peek())) {
        scanLineBreak();
        StringBuilder breaks = new StringBuilder();
        scanFlowScalarBreaks(breaks);
        if (breaks.isEmpty()) {
          text.append(' ');
        } else {
          text.append(breaks);
        }
      } else {
        text.append(s, start, pos);
      }
    }
  }

  /// After a line break in a quoted scalar: empty lines are kept as line
  /// breaks; the next line's leading white space is dropped.
  private void scanFlowScalarBreaks(StringBuilder breaks) {
    while (true) {
      if (atDocumentMarker()) {
        throw error("A document marker can't be inside a quoted scalar");
      }
      int spaces = 0;
      while (peek() == ' ') {
        forward();
        spaces++;
      }
      while (isWhite(peek())) {
        forward();
      }
      if (isBreak(peek())) {
        breaks.append(scanLineBreak());
        continue;
      }
      if (atEnd()) {
        return;
      }
      if (flowLevel == 0 && spaces <= indent) {
        throw error("A quoted scalar's lines must be indented more than its block", line, column);
      }
      return;
    }
  }

  /// An escape after its `\\`, which is at the line and column given.
  private void scanEscape(char e, StringBuilder text, int atLine, int atColumn) {
    switch (e) {
      case '0' -> text.append('\0');
      case 'a' -> text.append('\u0007');
      case 'b' -> text.append('\b');
      case 't', '\t' -> text.append('\t');
      case 'n' -> text.append('\n');
      case 'v' -> text.append('\u000B');
      case 'f' -> text.append('\f');
      case 'r' -> text.append('\r');
      case 'e' -> text.append('\u001B');
      case ' ' -> text.append(' ');
      case '"' -> text.append('"');
      case '/' -> text.append('/');
      case '\\' -> text.append('\\');
      case 'N' -> text.append('\u0085');
      case '_' -> text.append('\u00A0');
      case 'L' -> text.append('\u2028');
      case 'P' -> text.append('\u2029');
      case 'x' -> text.appendCodePoint(hexEscape(2, atLine, atColumn));
      case 'u' -> text.appendCodePoint(unicodeEscape(atLine, atColumn));
      case 'U' -> text.appendCodePoint(hexEscape(8, atLine, atColumn));
      default -> throw error("'\\" + e + "' isn't an escape", atLine, atColumn);
    }
  }

  /// A four-digit escape's character. Two in a row that are a UTF-16
  /// surrogate pair are one character, as JSON writes those past U+FFFF
  /// (U+1F600 as the escapes of U+D83D and U+DE00); a surrogate on its own
  /// is refused.
  private int unicodeEscape(int atLine, int atColumn) {
    int cp = hexDigits(4, atLine, atColumn);
    if (Character.isHighSurrogate((char) cp) && peek() == '\\' && peek(1) == 'u') {
      int low = 0;
      for (int i = 2; i < 6 && low >= 0; i++) {
        int d = hex(peek(i));
        low = d < 0 ? -1 : low * 16 + d;
      }
      if (low >= 0 && Character.isLowSurrogate((char) low)) {
        forward(6);
        return Character.toCodePoint((char) cp, (char) low);
      }
    }
    return checked(cp, atLine, atColumn);
  }

  private int hexEscape(int digits, int atLine, int atColumn) {
    return checked(hexDigits(digits, atLine, atColumn), atLine, atColumn);
  }

  private int hexDigits(int digits, int atLine, int atColumn) {
    int cp = 0;
    for (int i = 0; i < digits; i++) {
      int d = hex(peek());
      if (d < 0) {
        throw error("An escape needs " + digits + " hexadecimal digits", atLine, atColumn);
      }
      cp = cp * 16 + d;
      forward();
    }
    return cp;
  }

  /// The code point of an escape, if it is a character.
  private int checked(int cp, int atLine, int atColumn) {
    if (cp > 0x10FFFF) {
      throw error("An escape is past U+10FFFF", atLine, atColumn);
    }
    if (cp >= 0xD800 && cp <= 0xDFFF) {
      throw error("An escape can't be a surrogate (" + codePoint(cp) + ")", atLine, atColumn);
    }
    return cp;
  }


  // ---- plain scalars

  private void fetchPlain() {
    savePossibleSimpleKey();
    allowSimpleKey = false;
    tokens.add(scanPlain());
  }

  private Token scanPlain() {
    Token t = token(Kind.SCALAR);
    t.style = PLAIN;
    StringBuilder text = new StringBuilder();
    String spaces = "";
    int minIndent = indent + 1;
    while (true) {
      int start = pos;
      while (true) {
        char c = peek();
        if (isBlankOrEnd(c)) {
          break;
        }
        if (c == ':' && (isBlankOrEnd(peek(1)) || (flowLevel > 0 && isFlowIndicator(peek(1))))) {
          break;
        }
        if (flowLevel > 0 && isFlowIndicator(c)) {
          break;
        }
        forward();
      }
      if (pos == start) {
        break;
      }
      text.append(spaces);
      text.append(s, start, pos);
      String more = scanPlainSpaces();
      if (more.isEmpty() || peek() == '#' || (flowLevel == 0 && leadingSpaces < minIndent)) {
        break;
      }
      spaces = more;
    }
    t.value = text.toString();
    return t;
  }

  private int leadingSpaces;

  /// White space and line breaks inside a plain scalar: folded, or "" if a
  /// document marker ends it.
  private String scanPlainSpaces() {
    int start = pos;
    while (isWhite(peek())) {
      forward();
    }
    String whitespace = s.substring(start, pos);
    leadingSpaces = Integer.MAX_VALUE;
    if (!isBreak(peek())) {
      return whitespace;
    }
    scanLineBreak();
    if (flowLevel == 0) {
      allowSimpleKey = true;
    }
    StringBuilder breaks = new StringBuilder();
    while (true) {
      if (atDocumentMarker()) {
        return "";
      }
      int spaces = 0;
      while (peek() == ' ') {
        forward();
        spaces++;
      }
      leadingSpaces = spaces;
      while (isWhite(peek())) {
        forward();
      }
      if (isBreak(peek())) {
        scanLineBreak();
        breaks.append('\n');
        continue;
      }
      break;
    }
    return breaks.isEmpty() ? " " : breaks.toString();
  }
}
