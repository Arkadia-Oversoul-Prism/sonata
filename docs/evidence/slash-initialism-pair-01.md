# A slash between initialisms names one thing

**Trajectory:** S1 — playback truth and text correctness (text normalisation).
**Origin:** the observation `normalizer-punctuation-truth-01` recorded and left
unrepaired: *"`TCP/IP` on a line of its own is sentence-cased to `Tcp or ip` …
Inside a sentence it reads `TCP or IP`."*

## The defect, measured

`TextNormalizer.clean` produced, on the tree this change is based on
(`3e84c00`):

| Input | Before | After |
|---|---|---|
| `TCP/IP` | `Tcp or ip` | `TCP IP` |
| `The TCP/IP stack carries the packets.` | `The TCP or IP stack carries the packets.` | `The TCP IP stack carries the packets.` |
| `AC/DC` | `Ac or dc` | `AC DC` |
| `THE TCP/IP STORY` | `The tcp or ip story` | `The TCP IP story` |
| `Y/N` | `Y or n` | `Y or N` |
| `I/O` | `I or o` | `I or O` |

The recorded observation named `TCP/IP`. Measurement found the same rule
mangling every slash-joined initialism, so the repair is one rule and not a
special case for one string.

Two distinct faults sit behind it:

1. **The slash rule spoke a name as a choice.** `TCP/IP` is one protocol suite,
   so `or` is the wrong word. The rule was written for `his/her`, where `or`
   *is* right, and applied it to everything.
2. **The case rule saw the pair as one shouted word.** A whole line of capitals
   is sentence-cased, and the token scanner stopped at `/`, so `TCP` and `IP`
   were lowercased separately — `Tcp`, `ip`. The predicate also classified
   `TCP/IP` as a shouted heading while classifying `NASA API` as not one, which
   is inconsistent for the same shape of input.

## The repair

Structural, not a vocabulary. `ACRONYMS` stays explicit, because a heuristic
that guesses a token is an acronym turns `US` into `us` and changes meaning.
The new predicate only ever *preserves* case; it never rewrites it.

- `initialismRun(word)` — the parts of a slash-joined run (`TCP/IP` →
  `["TCP", "IP"]`), or `null`. One to five upper-case letters or digits per
  part, at least one letter per part, so `24/7` is a ratio and not a run.
- `isInitialismCompound(word)` — a run whose parts are all two letters or more.
  Those name one thing and are spoken with a pause: `TCP IP`.
- `isShoutedHeading` — a slash-joined run is all acronyms, so the line is not a
  shouted heading.
- `sentenceCase` — `/` is part of a word, and a slash-joined run is kept as-is.
- `normaliseSymbols` — a multi-letter initialism pair becomes a space, before
  the generic slash rule that inserts `or`.

## The boundary, stated and tested

A **single-letter** pair stays a choice and keeps `or`:

| Input | Output | Why |
|---|---|---|
| `A/B testing` | `A or B testing` | alternatives |
| `Y/N` | `Y or N` | yes or no — case kept, `or` kept |

`his/her`, `and/or` and `24/7` are untouched, and each has an existing
assertion that still passes.

## Tests

`ci/run-ci.sh --check` on this tree: **451 → 459 tests**, both jobs exit 0
(8 new nodes in `TextNormalizerPunctuationTest`, 17 → 18 tests in that class).

## Negative controls — each rule proved load-bearing

Every control reverted one rule, ran the class, and restored the file
byte-identically (`sha256 1a6d7d85…` for the source).

| Control | Reverted | Result |
|---|---|---|
| 1 | the compound rule in `normaliseSymbols` | **4 failures**: the four compound nodes. `A/B`, `Y/N`, `THE END` controls still pass |
| 2 | the `isShoutedHeading` change | **1 failure**: `a slash-joined initialism is not a shouted heading` |
| 3 | the `sentenceCase` change | **1 failure**: `a shouted line keeps an initialism pair` |

Controls 2 and 3 are each individually load-bearing and mutually redundant for
the bare `TCP/IP` input: either one alone keeps that line correct, which is why
both are asserted directly rather than inferred from `clean()`.

## Not run, and not claimed

- The Android Gradle build, lint and the instrumented device tests need the
  Android SDK and hardware. `ci/run-ci.sh` records `android_sdk=ABSENT`, so they
  are **NOT RUN** — never reported as passing.
- No device acceptance claim. This is a JVM-level text result.
- `I/O` still reads `I or O` rather than `I O`. A single-letter pair is
  genuinely ambiguous (`A/B` and `Y/N` are choices), so the compound rule
  deliberately stops at two letters. Recorded here rather than fixed by guess.
