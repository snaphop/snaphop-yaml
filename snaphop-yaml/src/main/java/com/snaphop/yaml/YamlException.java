package com.snaphop.yaml;

import java.io.Serial;

/// YAML that [YamlReader] refuses: not well-formed, a tag it doesn't take, a
/// key twice in a mapping, or past one of the reader's limits.
///
/// The message says what was wrong and where, such as
/// `The key "name" is in this mapping twice at line 3, column 1`.
public final class YamlException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  /// The line, from 1.
  private final int line;
  /// The column, from 1.
  private final int column;
  /// The problem, without where.
  private final String problem;

  YamlException(String problem, int line, int column) {
    super(problem + " at line " + line + ", column " + column);
    this.line = line;
    this.column = column;
    this.problem = problem;
  }

  /// The line of the problem.
  ///
  /// @return the line, from 1
  public int line() {
    return line;
  }

  /// The column of the problem, counted in Java `char`s.
  ///
  /// @return the column, from 1
  public int column() {
    return column;
  }

  /// The problem without where it is, such as
  /// `The key "name" is in this mapping twice`.
  ///
  /// @return the problem
  public String problem() {
    return problem;
  }
}
