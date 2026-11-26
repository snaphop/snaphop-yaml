# YAML test suite

From [yaml/yaml-test-suite](https://github.com/yaml/yaml-test-suite), the `data-2022-01-17`
tag of its `data` branch (commit 6ad3d2c6): the suite as files, one directory per case.

Each case is a directory named by its id (`229Q`), or a directory of numbered sub-cases
(`2G84/00`). In each:

| File | What it is |
|------|------------|
| `===` | The case's name |
| `in.yaml` | The YAML |
| `test.event` | The events a parser must produce, one per line (`+STR`, `+DOC`, `=VAL :a`, ...) |
| `in.json` | The value as JSON, when JSON can hold it |
| `error` | Present when the YAML is invalid and must be refused |
| `out.yaml`, `emit.yaml` | YAML written back by the reference; not used here |

Copied with `git archive data-2022-01-17` on 2026-11-25. One change: the `name/` and `tags/`
directories, which are indexes of symbolic links to the cases, were left out.

The suite is under the MIT license: see [LICENSE](LICENSE).
