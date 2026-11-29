# Development Guide

**There are no hard rules; these are guidelines.** The one rule that must be followed: the `main`
branch is linear, and we rebase instead of merging.

This guide is adapted from [snaphop-webauthn's](https://github.com/snaphop/snaphop-webauthn/blob/main/development.md), itself adapted from [snaphop-ical's](https://github.com/snaphop/snaphop-ical/blob/main/development.md), itself adapted from [Rainbow Gum's](https://github.com/jstachio/rainbowgum/blob/main/development.md).

## Git Workflow

Keep git commit titles under 72 chars.

PR branches done by humans should be squashed before being merged if the history is not worth
preserving or is confusing. Agents should not squash until told to.

An agent coauthors commits that make novel additions to the code base (a `Co-Authored-By`
trailer). Novel means complicated logic. It does not mean unit tests, refactoring, trivial
documentation adjustments, dependency updates and other mechanical changes. If in doubt, the
agent asks.

## Build

Always build with `./mvnw`, not a system installed `mvn`. The wrapper pins the Maven version
(`.mvn/wrapper/maven-wrapper.properties`).

```
./mvnw verify
```

`verify` is the whole check, and every warning fails it:

- javac lint (`-Xlint:all`) with warnings as errors.
- doclint on every doc comment that exists, private ones included.
- [Error Prone](https://errorprone.info) default checks.
- [NullAway](https://github.com/uber/NullAway) in JSpecify mode, for `@NullMarked` packages.
- `javadoc` on the library module: every public type and member needs a doc comment,
  with `@param` and `@return`.

The library targets Java 25 (`maven.compiler.release`): the oldest LTS that has Markdown doc
comments. The build needs JDK 25 or newer. `.sdkmanrc` names the JDK we build with.

### Modules

| Module | What it is |
|--------|------------|
| `snaphop-yaml` | The YAML reader: module and package `com.snaphop.yaml` |
| `test/snaphop-yaml-test` | End to end tests of `snaphop-yaml`, with SnakeYAML Engine and SnakeYAML as oracles, and the YAML test suite's JSON |
| `test/corpus` | Test data from other projects, each with its license and `UPSTREAM.md`; not a Maven module |

## Publishing

The library and its parent pom are published to SnapHop's Maven repository, as
[flylite](https://github.com/snaphop/flylite) is; Maven Central may come later. Test modules are
never installed or published.

| Repository | Deployed to | Read from |
|------------|-------------|-----------|
| Releases | `https://maven.snaphop.com/deploy/repository/public-release/` | `https://maven.snaphop.com/release` |
| Snapshots | `https://maven.snaphop.com/deploy/repository/public-snapshot/` | |

The deploy targets and their user names are in `.snaphop/settings.xml`. The password comes from
the `NEXUS_SNAPHOP_COM_PASSWORD` environment variable, a secret of the GitHub repository (the
name is older than the server, which is not Nexus).

- **A release:** `bin/release.sh` on `main`, clean and in sync with `origin/main`. It sets the
  version to `X.Y.Z`, runs `verify` with the `release` profile, commits `Release X.Y.Z`, tags
  `vX.Y.Z`, commits `Prepare X.Y.(Z+1)-SNAPSHOT`, and pushes `main` and the tag. The tag runs the
  `Deploy to SnapHop` workflow, which builds, tests and deploys that version. `NO_PUSH=true`
  stops before pushing. The `release` profile refuses a `SNAPSHOT` version or dependency, and a
  build without `-s .snaphop/settings.xml`.
- **A snapshot:** run the `Deploy to SnapHop` workflow by hand on a branch.
- **From this machine**, as a fallback: `bin/deploy.sh`, with the password in the environment.

An agent does not release, push a tag or deploy unless asked to.

## Testing

Prefer end to end tests over unit tests: YAML in, values or refusals out.

Prefer parameterized enum data driven tests over methods, for more permutations. A new case of
what the reader reads or refuses is one enum constant (`YamlReaderTest.Read`).

Tests belong in a test module in the `test` directory, not in the module they test, unless they
are very fast. Slow tests always go in a test module. So does any test that needs another
library. The library module's own tests are fast and self-contained so that mutation testing can
run them.

### The YAML test suite

[yaml-test-suite](https://github.com/yaml/yaml-test-suite) is the reference: about 400 cases,
each YAML with the events a parser must produce, the value as JSON, or a mark that it must be
refused. It is in `test/corpus/yaml-test-suite` (see its `UPSTREAM.md`), and three tests read it:

- `YamlTestSuiteTest` (library): every valid case's events exactly as its `test.event`, and every
  invalid case refused, each with the message in
  `snaphop-yaml/src/test/resources/yaml-test-suite-errors.expected`, reviewed by hand.
  `-Dyaml.errors.write=true` writes that file again, to review a change with `git diff`.
- `TestSuiteJsonTest`: every valid case's values the same as its `in.json`.
- `TestSuiteOracleTest`: every case read by SnakeYAML Engine and SnakeYAML too.

### Oracles

Other implementations may be used in test modules as oracles: give the same text to both and
compare. They never become dependencies of a library module.

- [SnakeYAML Engine](https://github.com/snakeyaml/snakeyaml-engine), YAML 1.2 with its core
  schema. The rule: where both read a document, the values are the same; where only the engine
  reads a valid one, this library refuses it by design (a tag outside the core schema, a key that
  is a collection, a key twice), listed in `TestSuiteOracleTest.BY_DESIGN`. Where the engine
  reads a case differently from the suite's own events, `ENGINE_WRONG` says how, and the test
  checks it still does, so that a fix in the engine is noticed.
- [SnakeYAML](https://github.com/snakeyaml/snakeyaml), YAML 1.1: counted, not asserted. YAML 1.1
  reads `yes`, `0123` and dates differently on purpose.

Keys compare by resolution: this library's keys are the text as written (`0x10`), the engine's
are resolved (`16`).

Data copied from other projects goes in `test/corpus/<project>`, with its license and an
`UPSTREAM.md` naming where it came from and any changes. Tests read it from there, by path.

### Random input

`Writer` (in the library's tests, copied into `snaphop-yaml-test`) writes a value as YAML in a way
picked at random from the legal ones: block or flow collections, compact and indentless
sequences, explicit keys, all five scalar styles, number bases, tags, anchors and aliases,
comments and blank lines. What `FuzzTest` asserts: every value reads back as itself, and the same
YAML damaged at random is read or refused with a `YamlException` and nothing else.
`RandomOracleTest` gives the same documents to SnakeYAML Engine: it must read them the same,
but where one of its known bugs explains the difference (`RandomOracleTest.engineBug`).

`PropertyTest` checks what holds for any such document: front matter reads back as its
mapping and body, and its errors are the YAML's own one line down; CR LF and CR read the same as
LF, errors included; `maxDepth` and `maxNodes` refuse exactly the documents past them, aliases
counted as what they stand for; and documents read together are the documents read alone.
`JsonIsYamlTest` writes random values as JSON, by Jackson and by a writer that takes every
liberty JSON allows, and reads them as YAML.

`-Dfuzz.iterations=N` sets how many (3000 by default), `-Dfuzz.seed=N` the seed in `FuzzTest`
and `PropertyTest`, and `-Doracle.show=true` prints each disagreement with the engine. Seed a
`Random` with a scrambled seed (`PropertyTest.random`) when the seeds are consecutive:
`new Random(seed)` gives nearly the same first `nextInt(4)` for thousands of seeds in a row.

### Mutation testing

With PIT (`STRONGER` mutators), on the library and its own tests:

```
./mvnw -pl snaphop-yaml -Pmutation -Dfuzz.iterations=300 test-compile org.pitest:pitest-maven:mutationCoverage
```

It writes `snaphop-yaml/target/pit-reports/index.html`. A surviving mutant needs a test, or is
equivalent (it can't change what the code does) and is left alone; code that only survivors cover
is often dead and goes.

### Golden strings

Assert a string whole. When a test checks a string the code makes (an error message, a warning,
written output, a `toString()`), it compares the entire string with `assertEquals`, the expected
string written as a Java text block (`"""`) when it is more than a line. A one-line string may be
a plain string literal. Do not use `contains`, `startsWith`, `endsWith` or a regular expression on
it: a partial assertion lets the rest of the string change unnoticed, while a golden string shows
the reader exactly what a user sees, and any change to it shows in the diff.

```java
assertEquals("""
    BEGIN:VCALENDAR
    VERSION:2.0
    ...
    END:VCALENDAR
    """, text.replace("\r\n", "\n"));
```

Where part of a string can't be known in advance (a location in random input, a temporary path, a
hash code, a time), replace only that part with a placeholder such as `{location}` and compare the
rest whole. Where the test knows the part, it builds it into the expected string instead. Where
any of a few strings is right, compare with the whole of each.

```java
String message = e.getMessage().replaceFirst(" at line \\d+, column \\d+ \\(offset \\d+\\)$", " at {location}");
assertEquals("A string is longer than the limit of " + limit + " bytes at {location}", message);
```

Partial matching is fine where a test is not checking a string's content: deciding what input it
generated, or recognizing that an oracle (another library) failed.

Do not write unit tests that are not end to end just to improve code coverage.

## Error Handling

Error messages are part of the UI and should be very clear with lots of context: what was
wrong, and where (a line and column). A key or number in a message is cut to 40 characters.
Errors are exceptions, never log messages: `YamlException` for YAML that is refused, with
`line()`, `column()` and `problem()`.

### No logging

The library does not log. A parser has no business writing to a log, and a logging dependency
would be the first runtime dependency. If something ever must be logged, use the
JDK's `System.Logger`, never SLF4J or any other logging library.

## Dependencies

The library module has no runtime dependencies. JSpecify (`org.jspecify`) is the one allowed
dependency, and only at compile time: `requires static transitive org.jspecify` in
`module-info.java`, `optional` in the pom.

No `sun.misc.Unsafe`, `jdk.internal` or other unsupported JDK API: the modules don't require
`jdk.unsupported`, and `ModuleTest` checks what it requires. Native code, if it is
ever needed, goes through the FFM API (Panama), never JNI.

Integration with any other library never goes into a library module. It goes into a module
of its own.

## API Design and Code Style

Minimize API surface and allow future flexibility. Limit packages to very few, as it is hard to
encapsulate across packages. The main package has the same name as the module:
`com.snaphop.yaml`.

Public types are prefixed with `Yaml`, so they aren't confused with other libraries' (SnakeYAML
has a `Yaml` too, but in another package).

Prefer interfaces over abstract classes. If an abstract adapter is worthwhile, prefix it with
`Abstract`. The prefix marks it as a skeleton for implementing a type, not a type with its own
identity, so nothing should check `instanceof` against it or take it as a parameter.

Protected methods of an abstract adapter class that a subclass implements or overrides are
prefixed with `do`. Interfaces do not need this.

Inner classes in public interfaces are public. Use top level package-private classes instead,
unless the nested type is meant to be public (a builder, a mode enum).

Most classes should be sealed or final; in other words, not extendable. Public interfaces are
sealed unless callers are meant to implement them.

Prefer putting a package-private implementation class in the same file as the public
interface it implements, rather than in its own file. Java allows multiple top level types per
file as long as only one is public. `YamlReader.java` is the example:
`DefaultYamlReader` lives alongside it. A separate file is fine once the implementation gets large enough that
co-locating it would hurt readability, but that should be the exception.

Prefer builders over getters and setters; builders are the only classes that get to be
mutable. A builder does not need a one to one mapping with what it builds; it can hand back
different implementations of a shared interface depending on what got configured. Builders are
preferred over static factory methods that take a pile of arguments.

Other than builders, the code is thread-safe. Results are immutable: records, sealed
interfaces, and lists from `List.copyOf`.

We use both `package-info.java` and `module-info.java`. Annotate the package with JSpecify's
`@NullMarked`, not the module, as that is not well supported.

Methods that may return null are suffixed with `OrNull`. Accessors follow modern record style
and are not prefixed with `get`.

Prefer a setting whose values name distinct modes over a boolean. `YamlReader.UnknownTags` with
`REFUSE` and `IGNORE` is the example, rather than an `ignoreUnknownTags(boolean)`.

Limits and other settings belong to a reader, set on its builder: never a global variable or a
system property.

Keep the existing two-space indentation and follow surrounding formatting.

### Javadoc

Doc comments are Markdown (`///`, JEP 467), not HTML `/** */`. Link with `[Type]` and
`[Type#method()]`; write code in backticks.

Public javadoc should never go into implementation details that are likely to change or are
hidden. Public javadoc should not reference package-private or private classes.

Package-private code needs no comments. When it has them, doclint checks them.

## Human specific

This is for humans: try not to write documentation targeted specifically at agents. We do not
make AGENTS.md files.

Colorful comments in code can add levity, and they make it clear an agent probably did not
write that code, but do not put them in javadoc.

We do not add license headers to source code; they add zero protection.

## Writing documentation

Never use a hyphen or dash as a parenthetical or some form of clause injection. A general rule:
if there is a space on both sides of the hyphen, an agent probably wrote it. Use multiple
sentences, colons, semicolons, parentheses, or best of all structured documentation.

Prefer structured documentation over giant paragraphs: ordered and unordered lists, and
sections.
