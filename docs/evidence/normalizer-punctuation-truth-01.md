# TextNormalizer — punctuation must not corrupt the words it reads

**Branch:** `fix/normalizer-punctuation-truth-01`
**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (`feature/sonata-tts-app`)
**Scope:** `TextNormalizer.stripMarkdown` and `TextNormalizer.normaliseSymbols`
only. No other module touched.

## The defects

The canvas normaliser is a capability the README lists as **Available now**, and
the S1 requirement names "correct heading, acronym, punctuation, and text
normalization" explicitly. Two punctuation rules produced wrong speech on
ordinary technical prose.

### 1 — `and/or` was spoken as `and or or`

The word-slash rule inserted "or" unconditionally:

```kotlin
t = t.replace(Regex("\\s*/\\s*"), " or ")
```

A slash already followed by a conjunction therefore gained a second one. Measured
against the base tree:

```text
in=<and/or>      out=<and or or>
in=<either/or>   out=<either or or>
```

"and/or" is common in exactly the documents this app reads. A doubled conjunction
is not a symbol the engine mispronounces; it is a word that should not be there.

### 2 — `snake_case_var` was spoken as `snakecasevar`

The italic rule treated any underscore pair as markdown emphasis:

```kotlin
t = t.replace(Regex("(\\*|_)(.*?)\\1"), "$2")
```

In `snake_case_var` it matched `_case_`, consumed both underscores, and left the
words joined. The later symbol rule that would have turned `_` into a space never
saw them. Measured against the base tree:

```text
in=<the snake_case_var is set>  out=<the snakecasevar is set>
in=<Open my_file_name.txt now.> out=<Open my file name.txt now.>
```

This contradicts a rule the project already states elsewhere. `TextUnderstanding`
enforces the CommonMark rule that an intraword `_` is **not** emphasis, and
regression `R17 snake_case is not emphasis` pins it. The canvas normaliser did
not apply the same rule, so two modules disagreed about the same text.

## The change

- The `_` italic rule now requires a word boundary on both sides
  (`(?<!\w)_([^_]+)_(?!\w)`), matching CommonMark and `R17`. A genuine `_emphasis_`
  still loses its underscores; an intraword `_` now reaches the symbol rule and
  becomes a space, so the words stay separate.
- The word-slash rule no longer doubles a conjunction already present
  (`\s*/\s*(?=(?:or|and)\b)` → space, before the general rule).

## Verification

Full harness, `ci/run-ci.sh --check`, on the branch tree:

```text
commit_sha=7c4e6a64e39e34685b06e2e1698cf9eb896b9720 tree_sha=d16e7ead601732eacc1090d9df6d5a8071e59b11 dirty_files=2
hygiene: no tracked bytecode cache
job 1 app core: exit=0
job 2 narration core: exit=0
SUMMARY total_tests=451 job1_exit=0 job2_exit=0
```

Base was **441** tests. The branch is **451**: the ten new nodes in
`TextNormalizerPunctuationTest`. No existing test changed behaviour.

### Negative controls

Each fix was reverted on its own and the new class re-run, then restored
byte-identically.

Reverting only the underscore fix reddens exactly its two tests:

```text
1) a file name keeps its words
2) a snake case identifier keeps its words
Tests run: 10,  Failures: 2
```

Reverting only the conjunction guard reddens exactly its two tests:

```text
1) either slash or is read once
2) and slash or is read once
Tests run: 10,  Failures: 2
```

Restored, the class is `OK (10 tests)`. The controls keep the rules from being
"fixed" by disabling them: the four control tests (`his/her`, `24/7`,
`red/blue/green`, `_very_`) still pass, so a rule that stops firing is caught as
well as one that fires too widely.

## What is not covered

- No device run. This is pure-JVM text transformation and needs none; the
  narration on a real engine is **UNVERIFIED** as before.
- No Android Gradle build here (no SDK in this environment). The changed file is
  pure JVM and is compiled by both `ci/run-ci.sh` and the Gradle unit-test job.

## Observations recorded, not repaired (separate scope)

Measured on the same probe run, left alone deliberately so this change stays
bounded:

- `TCP/IP` on a line of its own is sentence-cased to `Tcp or ip`, because a
  single-line all-caps input is treated as a shouted heading and `TCP` is not in
  the acronym set. Inside a sentence it reads `TCP or IP`.
- `$1,250` becomes `dollars 1250`, which the engine says as "dollars one thousand
  two hundred fifty" — the unit is spoken before the number, not after.

Both are candidate follow-ups with their own evidence; neither is in this diff.
