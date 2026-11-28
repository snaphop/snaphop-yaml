# snaphop-yaml

Reads YAML 1.2 into plain Java values, in the spirit of
[snaphop-jsonl](https://github.com/snaphop/snaphop-jsonl): no binding, no reflection, no objects
made from tags, and no dependencies. Written for front matter and configuration files, where
SnakeYAML is more than is needed and reads some of it wrongly for YAML 1.2.

```java
Object value = Yaml.read("""
    name: snaphop-yaml
    tags: [yaml, java]
    since: 2026-11-25
    """);
// {name=snaphop-yaml, tags=[yaml, java], since=2026-11-25}

YamlFrontMatter page = Yaml.readFrontMatter(Files.readString(Path.of("post.md")));
Map<String, Object> data = page.data(); // the mapping between the --- lines
String markdown = page.body();          // the rest
```

It is a 49 KB jar: one package, `com.snaphop.yaml`, in `module com.snaphop.yaml`, whose only
dependency is `requires static transitive org.jspecify` (compile time only).

## Status

Experimental. Expect the API to change before 1.0.

Releases are published to SnapHop's Maven repository:

```xml
<repositories>
  <repository>
    <id>snaphop-public-release</id>
    <url>https://maven.snaphop.com/release</url>
    <snapshots><enabled>false</enabled></snapshots>
  </repository>
</repositories>

<dependency>
  <groupId>com.snaphop</groupId>
  <artifactId>snaphop-yaml</artifactId>
  <version>0.1.0</version>
</dependency>
```

## What you get

| YAML | Java |
|------|------|
| a mapping | `Map<String, Object>`, in the document's order, unmodifiable |
| a sequence | `List<Object>`, unmodifiable |
| `~`, `null`, `Null`, `NULL`, nothing | `null` |
| `true`, `True`, `TRUE`, `false`, ... | `Boolean` |
| `12`, `-3`, `0o17`, `0x1F` | `Long`, or `BigInteger` past a `long` |
| `1.5`, `1e3`, `.inf`, `-.inf`, `.nan` | `Double` |
| anything else, and every quoted or block scalar | `String` |

Scalars are resolved by YAML 1.2's core schema, which is where YAML 1.1 (and so SnakeYAML)
differs most:

| | YAML 1.2 (this library, SnakeYAML Engine) | YAML 1.1 (SnakeYAML) |
|---|---|---|
| `no`, `yes`, `on`, `off` | strings | booleans: Norway's country code `NO` is `false` |
| `0123` | the integer 123 | octal 83 |
| `2026-11-25` | a string | a `Date` |
| `1_000` | a string | 1000 |
| `!!com.example.Thing` | refused | an object of that class with SnakeYAML's defaults before 2.0 (CVE-2022-1471) |

One place this library follows the other implementations rather than the letter of the spec: a
top-level block scalar's indentation indicator counts from column 0, as libyaml, PyYAML and
SnakeYAML read it (and PyYAML writes it), so `--- |2` means content at column 2.

Keys are strings: the key's text as written. `1: a` has the key `"1"`, and `0x10: a` the key
`"0x10"`. A key that is a collection (`? [a, b]`) is refused, and so is a key twice in a mapping.
An alias is the same Java object as its anchor.

JSON is YAML 1.2, and reads as it would as JSON, `\uD83D\uDE00` (a surrogate pair, as JSON
escapes a character past U+FFFF) included; a lone surrogate is refused. Two exceptions: a key
longer than 1024 characters (YAML needs `? ` before it), and the noncharacters U+FFFE and U+FFFF
unescaped, which this library refuses anywhere.

### What it refuses

As a `YamlException` with the line and column, such as
`The key "name" is in this mapping twice at line 3, column 1`:

- YAML that isn't well-formed (every invalid case of the YAML test suite, with messages such as
  `A block mapping can't start in the middle of a line; quote the scalar if the ':' is part of it`);
- a key twice in a mapping, or a key that is a collection;
- an alias before its anchor, or inside it;
- a tag outside the core schema (`!color`, `!!timestamp`), unless the reader is set to ignore
  them, and a scalar its tag doesn't fit (`!!int ten`);
- anything past one of the reader's limits.

## Untrusted YAML

`Yaml` reads with no limit on nodes or numbers. For YAML nobody vouches for, use a reader with
limits; they belong to the reader, never to a global setting or a system property:

```java
YamlReader reader = YamlReader.builder()
    .maxNodes(100_000)
    .maxNumberLength(1000)
    .build();
Object value = reader.read(yaml);
```

| Limit | Default | Suggested for untrusted YAML | Why |
|-------|---------|------------------------------|-----|
| `maxNodes` | none | 100,000, or what your documents need | Counts each alias as all of its anchor's nodes. Aliases are read as shared objects, so the "billion laughs" (aliases to aliases) reads quickly into little memory, but anything that walks the result meets every node |
| `maxNumberLength` | none | 1000 | A 100,000-digit integer takes time to read as a `BigInteger` that grows faster than its length |
| `maxDepth` | 100 | 100 | Collections nested deeper are refused, counting each alias as its anchor's collections, so no value read is deeper. Reading never recurses, so it is about what your code does with the result |
| the whole input | | yours to bound | The reader takes a `String` already in memory |

`unknownTags(UnknownTags.IGNORE)` reads a node with another tag as if it had none, rather than
refusing the document.

## How it is tested

- **The YAML test suite** ([yaml-test-suite](https://github.com/yaml/yaml-test-suite), all 402
  cases): the events of each of the 308 valid cases exactly as the suite's, and each of the 94
  invalid cases refused, with its message reviewed by hand. The values of the 279 valid cases with
  JSON are that JSON.
- **Oracles**: every case is also read by [SnakeYAML
  Engine](https://github.com/snakeyaml/snakeyaml-engine) (YAML 1.2) and
  [SnakeYAML](https://github.com/snakeyaml/snakeyaml) (YAML 1.1).
  - Where this library and SnakeYAML Engine both read a case, they read the same values, but for
    one case where the engine differs from the suite.
  - The engine refuses 35 valid cases this library reads, and reads 7 invalid ones.
  - This library refuses 32 valid cases on purpose: tags outside the core schema, keys that are
    collections, and a mapping with two empty keys.
- **Every legal way**: random values written as YAML in a way picked at random (block or flow,
  compact and indentless sequences, explicit keys, all five scalar styles, number bases, tags,
  anchors and aliases, comments), which must read back as themselves. The same documents
  damaged at random are read or refused with a `YamlException`, never another exception.
- **The same random documents read by SnakeYAML Engine**: of 30,000, it reads 29,167 the same.
  Every other one is explained by one of its bugs: it fails on `+.inf`, refuses the `\L` and `\P`
  escapes, and reads U+0085, U+2028 and U+2029 as line breaks, as YAML 1.1 did.
  Damaged, the documents show more: it reads `!!bool FALS` and `!!null nll` as null, takes `#`
  right after a quoted scalar as a comment, and refuses anchors with a `.` in their name,
  reserved directives such as `%Y'ML`, and a stream of only a comment and `...`.
- **Properties of any document**: front matter of any mapping, with any of its fences and line
  breaks, reads back as the mapping and the body after it, and an error in it is the YAML's own
  error one line down. CR LF and CR read as LF does, errors included. `maxDepth` and `maxNodes`
  refuse exactly the documents past them. Documents read together are the documents read alone.
- **JSON is YAML**: random values written as JSON, by Jackson (compact, indented, and escaping
  everything past ASCII) and by a writer that takes every liberty JSON allows, read as the same
  values.
- **Mutation testing** with PIT (see [development.md](development.md)): the library's own tests
  kill 92% of its mutants (the scanner 90%, the parser and composer 94%). Many survivors are
  equivalent: bookkeeping kept from libyaml's design that later steps make redundant.

## Building

```
./mvnw verify
```

See [development.md](development.md).

## License

[Zero-Clause BSD](LICENSE).
