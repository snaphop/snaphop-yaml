package com.snaphop.yaml;

import com.snaphop.yaml.Parser.Event;
import java.util.ArrayList;
import java.util.List;

/// Events in the YAML test suite's notation (`test.event`).
final class Events {

  private Events() {}

  static List<String> of(String yaml) {
    Parser p = new Parser(new Scanner(yaml, 0));
    List<String> out = new ArrayList<>();
    while (true) {
      Event e = p.next();
      out.add(format(e));
      if (e.type() == Parser.Type.STREAM_END) {
        return out;
      }
    }
  }

  static String format(Event e) {
    StringBuilder b = new StringBuilder();
    switch (e.type()) {
      case STREAM_START -> b.append("+STR");
      case STREAM_END -> b.append("-STR");
      case DOCUMENT_START -> b.append(e.explicit() ? "+DOC ---" : "+DOC");
      case DOCUMENT_END -> b.append(e.explicit() ? "-DOC ..." : "-DOC");
      case MAPPING_START -> b.append(e.flow() ? "+MAP {}" : "+MAP");
      case SEQUENCE_START -> b.append(e.flow() ? "+SEQ []" : "+SEQ");
      case MAPPING_END -> b.append("-MAP");
      case SEQUENCE_END -> b.append("-SEQ");
      case ALIAS -> b.append("=ALI *").append(e.value());
      case SCALAR -> b.append("=VAL");
    }
    if (e.anchor() != null) {
      b.append(" &").append(e.anchor());
    }
    if (e.tag() != null) {
      b.append(" <").append(e.tag()).append('>');
    }
    if (e.type() == Parser.Type.SCALAR) {
      b.append(' ').append(e.style());
      for (int i = 0; i < e.value().length(); i++) {
        char c = e.value().charAt(i);
        switch (c) {
          case '\\' -> b.append("\\\\");
          case '\n' -> b.append("\\n");
          case '\t' -> b.append("\\t");
          case '\r' -> b.append("\\r");
          case '\b' -> b.append("\\b");
          default -> b.append(c);
        }
      }
    }
    return b.toString();
  }
}
