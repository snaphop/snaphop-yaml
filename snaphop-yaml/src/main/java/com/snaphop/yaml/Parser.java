package com.snaphop.yaml;

import com.snaphop.yaml.Scanner.Kind;
import com.snaphop.yaml.Scanner.Token;
import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/// Turns tokens into events, one at a time: the YAML test suite's events
/// (`+STR`, `+DOC`, `+MAP`, `=VAL`, ...). A state machine with a stack, as
/// in libyaml and PyYAML, so nesting costs no Java stack.
final class Parser {

  enum Type {
    STREAM_START,
    STREAM_END,
    DOCUMENT_START,
    DOCUMENT_END,
    MAPPING_START,
    MAPPING_END,
    SEQUENCE_START,
    SEQUENCE_END,
    SCALAR,
    ALIAS
  }

  /// An event. A scalar's `style` is [Scanner#PLAIN], `'`, `"`, `|` or `>`;
  /// `value` is its text, or an alias's anchor. `explicit` is a document's
  /// `---` or `...`; `flow` a collection's brackets.
  record Event(
      Type type,
      @Nullable String anchor,
      @Nullable String tag,
      String value,
      char style,
      boolean flow,
      boolean explicit,
      int line,
      int column) {

    static Event of(Type type, Token at) {
      return new Event(type, null, null, "", '\0', false, false, at.line, at.column);
    }
  }

  private enum State {
    STREAM_START,
    IMPLICIT_DOCUMENT_START,
    DOCUMENT_START,
    DOCUMENT_CONTENT,
    DOCUMENT_END,
    BLOCK_NODE,
    BLOCK_SEQUENCE_FIRST_ENTRY,
    BLOCK_SEQUENCE_ENTRY,
    INDENTLESS_SEQUENCE_ENTRY,
    BLOCK_MAPPING_FIRST_KEY,
    BLOCK_MAPPING_KEY,
    BLOCK_MAPPING_VALUE,
    FLOW_SEQUENCE_FIRST_ENTRY,
    FLOW_SEQUENCE_ENTRY,
    FLOW_SEQUENCE_ENTRY_MAPPING_KEY,
    FLOW_SEQUENCE_ENTRY_MAPPING_VALUE,
    FLOW_SEQUENCE_ENTRY_MAPPING_END,
    FLOW_MAPPING_FIRST_KEY,
    FLOW_MAPPING_KEY,
    FLOW_MAPPING_VALUE,
    END
  }

  static final String CORE = "tag:yaml.org,2002:";

  private final Scanner scanner;
  private final ArrayDeque<State> states = new ArrayDeque<>();
  private State state = State.STREAM_START;
  private final Map<String, String> tagHandles = new HashMap<>();
  private @Nullable Event peeked;
  /// Whether the last document ended with `...`: a directive may only
  /// follow one that did.
  private boolean lastDocumentExplicitEnd = true;

  Parser(Scanner scanner) {
    this.scanner = scanner;
  }

  YamlException error(String problem, Token at) {
    return scanner.error(problem, at);
  }

  /// The token isn't what the collection can hold next. A block collection
  /// starting where one can't is a line indented wrongly.
  private YamlException unexpected(String expected, Token t) {
    if (t.kind == Kind.BLOCK_MAPPING_START || t.kind == Kind.BLOCK_SEQUENCE_START) {
      String what = t.kind == Kind.BLOCK_MAPPING_START ? "mapping" : "sequence";
      return error("A block " + what + " can't start here; check this line's indentation", t);
    }
    return error("Expected " + expected + ", but found " + t.describe(), t);
  }

  Event peek() {
    Event e = peeked;
    if (e == null) {
      e = produce();
      peeked = e;
    }
    return e;
  }

  Event next() {
    Event e = peek();
    peeked = null;
    return e;
  }

  private Event produce() {
    return switch (state) {
      case STREAM_START -> streamStart();
      case IMPLICIT_DOCUMENT_START -> documentStart(true);
      case DOCUMENT_START -> documentStart(false);
      case DOCUMENT_CONTENT -> documentContent();
      case DOCUMENT_END -> documentEnd();
      case BLOCK_NODE -> node(false);
      case BLOCK_SEQUENCE_FIRST_ENTRY -> blockSequenceEntry(true);
      case BLOCK_SEQUENCE_ENTRY -> blockSequenceEntry(false);
      case INDENTLESS_SEQUENCE_ENTRY -> indentlessSequenceEntry();
      case BLOCK_MAPPING_FIRST_KEY -> blockMappingKey(true);
      case BLOCK_MAPPING_KEY -> blockMappingKey(false);
      case BLOCK_MAPPING_VALUE -> blockMappingValue();
      case FLOW_SEQUENCE_FIRST_ENTRY -> flowSequenceEntry(true);
      case FLOW_SEQUENCE_ENTRY -> flowSequenceEntry(false);
      case FLOW_SEQUENCE_ENTRY_MAPPING_KEY -> flowSequenceEntryMappingKey();
      case FLOW_SEQUENCE_ENTRY_MAPPING_VALUE -> flowSequenceEntryMappingValue();
      case FLOW_SEQUENCE_ENTRY_MAPPING_END -> flowSequenceEntryMappingEnd();
      case FLOW_MAPPING_FIRST_KEY -> flowMappingKey(true);
      case FLOW_MAPPING_KEY -> flowMappingKey(false);
      case FLOW_MAPPING_VALUE -> flowMappingValue();
      case END -> throw new IllegalStateException("No events after the end");
    };
  }

  private State pop() {
    return states.pop();
  }

  // ---- stream and documents

  private Event streamStart() {
    Token t = scanner.next();
    state = State.IMPLICIT_DOCUMENT_START;
    return Event.of(Type.STREAM_START, t);
  }

  private Event documentStart(boolean implicitAllowed) {
    while (scanner.check(Kind.DOCUMENT_END)) {
      scanner.next();
      lastDocumentExplicitEnd = true;
    }
    Token t = scanner.peekToken();
    if ((implicitAllowed || lastDocumentExplicitEnd)
        && t.kind != Kind.DIRECTIVE
        && t.kind != Kind.DOCUMENT_START
        && t.kind != Kind.STREAM_END) {
      // A bare document: no directives, no "---".
      resetTagHandles();
      states.push(State.DOCUMENT_END);
      state = State.BLOCK_NODE;
      return Event.of(Type.DOCUMENT_START, t);
    }
    if (t.kind == Kind.STREAM_END) {
      scanner.next();
      state = State.END;
      return Event.of(Type.STREAM_END, t);
    }
    if (t.kind == Kind.DIRECTIVE && !lastDocumentExplicitEnd) {
      throw error("A directive after a document needs '...' to end that document first", t);
    }
    processDirectives();
    Token start = scanner.peekToken();
    if (start.kind != Kind.DOCUMENT_START) {
      throw error("Expected '---' after the directives, but found " + start.describe(), start);
    }
    scanner.next();
    states.push(State.DOCUMENT_END);
    state = State.DOCUMENT_CONTENT;
    return new Event(Type.DOCUMENT_START, null, null, "", '\0', false, true, start.line, start.column);
  }

  private void resetTagHandles() {
    tagHandles.clear();
    tagHandles.put("!", "!");
    tagHandles.put("!!", CORE);
  }

  private void processDirectives() {
    resetTagHandles();
    boolean version = false;
    while (scanner.check(Kind.DIRECTIVE)) {
      Token d = scanner.next();
      if (d.value.equals("YAML")) {
        if (version) {
          throw error("A document can have only one YAML directive", d);
        }
        version = true;
        String v = d.params.get(0);
        if (!v.startsWith("1.")) {
          throw error("YAML " + v + " isn't supported; this reads YAML 1.x", d);
        }
      } else if (d.value.equals("TAG")) {
        String handle = d.params.get(0);
        if (tagHandles.containsKey(handle) && !isDefault(handle)) {
          throw error("The tag handle " + handle + " is defined twice", d);
        }
        tagHandles.put(handle, d.params.get(1));
      }
      // Other directives are reserved, and ignored.
    }
  }

  private boolean isDefault(String handle) {
    String prefix = tagHandles.get(handle);
    return (handle.equals("!") && "!".equals(prefix)) || (handle.equals("!!") && CORE.equals(prefix));
  }

  private Event documentContent() {
    Kind k = scanner.peekToken().kind;
    if (k == Kind.DIRECTIVE || k == Kind.DOCUMENT_START || k == Kind.DOCUMENT_END || k == Kind.STREAM_END) {
      state = pop();
      return emptyScalar(scanner.peekToken());
    }
    return node(false);
  }

  private Event documentEnd() {
    Token t = scanner.peekToken();
    boolean explicit = false;
    if (t.kind == Kind.DOCUMENT_END) {
      scanner.next();
      explicit = true;
    } else if (t.kind != Kind.DOCUMENT_START && t.kind != Kind.STREAM_END && t.kind != Kind.DIRECTIVE) {
      throw unexpected("the end of the document", t);
    }
    lastDocumentExplicitEnd = explicit;
    state = State.DOCUMENT_START;
    return new Event(Type.DOCUMENT_END, null, null, "", '\0', false, explicit, t.line, t.column);
  }

  // ---- nodes

  private Event emptyScalar(Token at) {
    return new Event(Type.SCALAR, null, null, "", Scanner.PLAIN, false, false, at.line, at.column);
  }

  /// A node, or an alias. Block collections can't start in a flow
  /// collection, as the scanner gives no block tokens there.
  private Event node(boolean indentlessSequence) {
    Token t = scanner.peekToken();
    if (t.kind == Kind.ALIAS) {
      scanner.next();
      state = pop();
      return new Event(Type.ALIAS, null, null, t.value, '\0', false, false, t.line, t.column);
    }
    String anchor = null;
    String tag = null;
    Token start = t;
    Token tagToken = null;
    if (t.kind == Kind.ANCHOR) {
      anchor = scanner.next().value;
      if (scanner.check(Kind.TAG)) {
        tagToken = scanner.next();
      }
    } else if (t.kind == Kind.TAG) {
      tagToken = scanner.next();
      if (scanner.check(Kind.ANCHOR)) {
        anchor = scanner.next().value;
      }
    }
    if (tagToken != null) {
      tag = resolveTag(tagToken);
    }
    t = scanner.peekToken();
    if (t.kind == Kind.ALIAS) {
      throw error("An alias can't have an anchor or a tag", t);
    }
    if (indentlessSequence && t.kind == Kind.BLOCK_ENTRY) {
      state = State.INDENTLESS_SEQUENCE_ENTRY;
      return new Event(Type.SEQUENCE_START, anchor, tag, "", '\0', false, false, t.line, t.column);
    }
    if (t.kind == Kind.SCALAR) {
      scanner.next();
      state = pop();
      return new Event(Type.SCALAR, anchor, tag, t.value, t.style, false, false, start.line, start.column);
    }
    if (t.kind == Kind.FLOW_SEQUENCE_START) {
      state = State.FLOW_SEQUENCE_FIRST_ENTRY;
      return new Event(Type.SEQUENCE_START, anchor, tag, "", '\0', true, false, start.line, start.column);
    }
    if (t.kind == Kind.FLOW_MAPPING_START) {
      state = State.FLOW_MAPPING_FIRST_KEY;
      return new Event(Type.MAPPING_START, anchor, tag, "", '\0', true, false, start.line, start.column);
    }
    if (t.kind == Kind.BLOCK_SEQUENCE_START) {
      state = State.BLOCK_SEQUENCE_FIRST_ENTRY;
      return new Event(Type.SEQUENCE_START, anchor, tag, "", '\0', false, false, start.line, start.column);
    }
    if (t.kind == Kind.BLOCK_MAPPING_START) {
      state = State.BLOCK_MAPPING_FIRST_KEY;
      return new Event(Type.MAPPING_START, anchor, tag, "", '\0', false, false, start.line, start.column);
    }
    if (anchor != null || tag != null) {
      state = pop();
      return new Event(Type.SCALAR, anchor, tag, "", Scanner.PLAIN, false, false, start.line, start.column);
    }
    throw unexpected("a value", t);
  }

  private String resolveTag(Token t) {
    String handle = t.handle;
    if (handle == null) {
      return t.value;
    }
    String prefix = tagHandles.get(handle);
    if (prefix == null) {
      throw error("The tag handle " + handle + " isn't defined by a TAG directive", t);
    }
    return prefix + t.value;
  }

  // ---- block collections

  private Event blockSequenceEntry(boolean first) {
    if (first) {
      scanner.next();
    }
    Token t = scanner.peekToken();
    if (t.kind == Kind.BLOCK_ENTRY) {
      scanner.next();
      Token after = scanner.peekToken();
      if (after.kind != Kind.BLOCK_ENTRY && after.kind != Kind.BLOCK_END) {
        states.push(State.BLOCK_SEQUENCE_ENTRY);
        return node(false);
      }
      state = State.BLOCK_SEQUENCE_ENTRY;
      return emptyScalar(t);
    }
    if (t.kind != Kind.BLOCK_END) {
      throw unexpected("'-' or less indentation in a block sequence", t);
    }
    scanner.next();
    state = pop();
    return Event.of(Type.SEQUENCE_END, t);
  }

  private Event indentlessSequenceEntry() {
    Token t = scanner.peekToken();
    if (t.kind == Kind.BLOCK_ENTRY) {
      scanner.next();
      Kind k = scanner.peekToken().kind;
      if (k != Kind.BLOCK_ENTRY && k != Kind.KEY && k != Kind.VALUE && k != Kind.BLOCK_END) {
        states.push(State.INDENTLESS_SEQUENCE_ENTRY);
        return node(false);
      }
      state = State.INDENTLESS_SEQUENCE_ENTRY;
      return emptyScalar(t);
    }
    state = pop();
    return Event.of(Type.SEQUENCE_END, t);
  }

  private Event blockMappingKey(boolean first) {
    if (first) {
      scanner.next();
    }
    Token t = scanner.peekToken();
    if (t.kind == Kind.KEY) {
      scanner.next();
      Kind k = scanner.peekToken().kind;
      if (k != Kind.KEY && k != Kind.VALUE && k != Kind.BLOCK_END) {
        states.push(State.BLOCK_MAPPING_VALUE);
        return node(true);
      }
      state = State.BLOCK_MAPPING_VALUE;
      return emptyScalar(t);
    }
    if (t.kind == Kind.VALUE) {
      state = State.BLOCK_MAPPING_VALUE;
      return emptyScalar(t);
    }
    if (t.kind != Kind.BLOCK_END) {
      throw unexpected("a key or less indentation in a block mapping", t);
    }
    scanner.next();
    state = pop();
    return Event.of(Type.MAPPING_END, t);
  }

  private Event blockMappingValue() {
    Token t = scanner.peekToken();
    if (t.kind == Kind.VALUE) {
      scanner.next();
      Kind k = scanner.peekToken().kind;
      if (k != Kind.KEY && k != Kind.VALUE && k != Kind.BLOCK_END) {
        states.push(State.BLOCK_MAPPING_KEY);
        return node(true);
      }
      state = State.BLOCK_MAPPING_KEY;
      return emptyScalar(t);
    }
    state = State.BLOCK_MAPPING_KEY;
    return emptyScalar(t);
  }

  // ---- flow collections

  private Event flowSequenceEntry(boolean first) {
    if (first) {
      scanner.next();
    }
    Token t = scanner.peekToken();
    if (t.kind != Kind.FLOW_SEQUENCE_END) {
      if (!first) {
        if (t.kind != Kind.FLOW_ENTRY) {
          throw unexpected("',' or ']' in a flow sequence", t);
        }
        scanner.next();
        t = scanner.peekToken();
      }
      if (t.kind == Kind.KEY) {
        state = State.FLOW_SEQUENCE_ENTRY_MAPPING_KEY;
        return new Event(Type.MAPPING_START, null, null, "", '\0', true, false, t.line, t.column);
      }
      if (t.kind == Kind.VALUE) {
        state = State.FLOW_SEQUENCE_ENTRY_MAPPING_VALUE;
        Event start = new Event(Type.MAPPING_START, null, null, "", '\0', true, false, t.line, t.column);
        pendingEmptyKey = true;
        return start;
      }
      if (t.kind != Kind.FLOW_SEQUENCE_END) {
        states.push(State.FLOW_SEQUENCE_ENTRY);
        return node(false);
      }
    }
    scanner.next();
    state = pop();
    return Event.of(Type.SEQUENCE_END, t);
  }

  /// A single-pair mapping in a flow sequence with an empty key (`[: v]`):
  /// the empty key comes before the value.
  private boolean pendingEmptyKey;

  private Event flowSequenceEntryMappingKey() {
    Token t = scanner.next();
    Kind k = scanner.peekToken().kind;
    if (k != Kind.VALUE && k != Kind.FLOW_ENTRY && k != Kind.FLOW_SEQUENCE_END) {
      states.push(State.FLOW_SEQUENCE_ENTRY_MAPPING_VALUE);
      return node(false);
    }
    state = State.FLOW_SEQUENCE_ENTRY_MAPPING_VALUE;
    return emptyScalar(t);
  }

  private Event flowSequenceEntryMappingValue() {
    Token t = scanner.peekToken();
    if (pendingEmptyKey) {
      pendingEmptyKey = false;
      return emptyScalar(t);
    }
    if (t.kind == Kind.VALUE) {
      scanner.next();
      Kind k = scanner.peekToken().kind;
      if (k != Kind.FLOW_ENTRY && k != Kind.FLOW_SEQUENCE_END) {
        states.push(State.FLOW_SEQUENCE_ENTRY_MAPPING_END);
        return node(false);
      }
    }
    state = State.FLOW_SEQUENCE_ENTRY_MAPPING_END;
    return emptyScalar(t);
  }

  private Event flowSequenceEntryMappingEnd() {
    state = State.FLOW_SEQUENCE_ENTRY;
    return Event.of(Type.MAPPING_END, scanner.peekToken());
  }

  private Event flowMappingKey(boolean first) {
    if (first) {
      scanner.next();
    }
    Token t = scanner.peekToken();
    if (t.kind != Kind.FLOW_MAPPING_END) {
      if (!first) {
        if (t.kind != Kind.FLOW_ENTRY) {
          throw unexpected("',' or '}' in a flow mapping", t);
        }
        scanner.next();
        t = scanner.peekToken();
      }
      if (t.kind == Kind.KEY) {
        scanner.next();
        Kind k = scanner.peekToken().kind;
        if (k != Kind.VALUE && k != Kind.FLOW_ENTRY && k != Kind.FLOW_MAPPING_END) {
          states.push(State.FLOW_MAPPING_VALUE);
          return node(false);
        }
        state = State.FLOW_MAPPING_VALUE;
        return emptyScalar(t);
      }
      if (t.kind == Kind.VALUE) {
        state = State.FLOW_MAPPING_VALUE;
        return emptyScalar(t);
      }
      if (t.kind != Kind.FLOW_MAPPING_END) {
        // A key with no ':' after it: its value is empty.
        states.push(State.FLOW_MAPPING_VALUE);
        return node(false);
      }
    }
    scanner.next();
    state = pop();
    return Event.of(Type.MAPPING_END, t);
  }

  private Event flowMappingValue() {
    Token t = scanner.peekToken();
    if (t.kind == Kind.VALUE) {
      scanner.next();
      Kind k = scanner.peekToken().kind;
      if (k != Kind.FLOW_ENTRY && k != Kind.FLOW_MAPPING_END) {
        states.push(State.FLOW_MAPPING_KEY);
        return node(false);
      }
    }
    state = State.FLOW_MAPPING_KEY;
    return emptyScalar(t);
  }
}
