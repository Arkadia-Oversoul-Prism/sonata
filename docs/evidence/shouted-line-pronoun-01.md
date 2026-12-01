# TextNormalizer — the first-person pronoun must survive a shouted heading

**Branch:** `fix/normalizer-punctuation-truth-01` (continuation of PR #15)
**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (`feature/sonata-tts-app`)
**Parent head:** `49dd2649b80ab23d1df95cc02783d866bd7d706b`
**Scope:** `TextNormalizer.sentenceCase` only, plus its tests. No other function,
module or rule changed.

## The defect

`sentenceCase` exists to fix one of the directive's own device observations —
"uppercase headings spoken unnaturally" — by lowercasing an all-caps line so an
engine reads it as a sentence instead of spelling it out. It kept known acronyms
verbatim and, after PR #15's earlier revision, kept slash-joined initialisms.

It had no third category for the first-person pronoun. `I` is the one English
word that is always capitalised, wherever it falls in a sentence, so a shouted
line containing it was spoken from text that is not English:

| Input | Before | After |
|---|---|---|
| `THEY SAW ME AND I LEFT` | `They saw me and i left` | `They saw me and I left` |
| `SHE SAID I'D LEFT` | `She said i'd left` | `She said I'd left` |
| `WE KNOW I'LL COME` | `We know i'll come` | `We know I'll come` |
| `PART I` | `Part i` | `Part I` |

`I AM HERE` was already correct **only because it is the first word**, which is
why the defect survived: the one input a reader is likely to try by hand passes.
The same is true of `I'M HERE`. A test that only tried a leading `I` would have
reported the function correct.

The last row is the same rule seen from the other side: the numeral `I` in a part
or chapter number is also always capital.

## Why it is not "a shouted word that starts with I"

The obvious shorthand — treat any word starting with `I` as the pronoun — is
wrong in both directions. Measured under a prefix-match predicate: `THE ITEM IS
HERE` became `The Item is here` and `I'M SURE IT IS` became `I'm sure It is`. The
rule is an explicit set (`I`, `I'M`, `I'D`, `I'LL`, `I'VE`), which is also the
reason it is not expressed by adding `I` to `ACRONYMS`: that set is emitted
*verbatim*, so `I'M` would have come out as `I'M` rather than `I'm`.

The pronoun takes the same capitalisation the first word takes, so the two
branches share one expression and the rule is idempotent.

## Tests

Six nodes added to `TextNormalizerCaseTest` — three assertions of the defect and
three controls:

| Node | Kind |
|---|---|
| `a shouted line keeps the first-person pronoun capitalised` | defect |
| `a shouted line keeps a pronoun contraction capitalised` | defect |
| `a numeral one at the end of a heading keeps its capital` | defect |
| `the pronoun as the first word is unchanged` | control |
| `a word that merely starts with I is not the pronoun` | control (set membership) |
| `a lowercase pronoun in prose is left alone` | control (rule scope) |

The set-membership control places its `I`-words **mid-line**. As a first word the
pronoun branch and the ordinary branch produce the same output, so a leading
`ITEM` would not have discriminated between the repair and the prefix match.

## Measured

`ci/run-ci.sh --check`, JDK 21 + kotlinc 1.9.22 + the nine pinned classpath jars:

| Tree | Result |
|---|---|
| parent `49dd264` | `total_tests=459 job1_exit=0 job2_exit=0` |
| this change | `total_tests=465 job1_exit=0 job2_exit=0` |

`459 + 6` — the six added nodes, and nothing else moved.

### Negative control A — the source change reverted, the tests kept

`Tests run: 19, Failures: 3`, and the three are exactly the defect assertions:

```text
1) a shouted line keeps a pronoun contraction capitalised
   expected:<She said [I]'d left> but was:<She said [i]'d left>
2) a numeral one at the end of a heading keeps its capital
   expected:<Part [I]> but was:<Part [i]>
3) a shouted line keeps the first-person pronoun capitalised
   expected:<They saw me and [I] left> but was:<They saw me and [i] left>
```

The three controls pass on the reverted tree, which is the discrimination that
matters: reverting the repair changes the pronoun's case and nothing else. The
source was then restored byte-identically (`sha256 2c54c190…`) and the harness
returned `465`.

### Negative control B — the predicate widened to a prefix match

`Tests run: 19, Failures: 2`:

```text
1) a word that merely starts with I is not the pronoun
   expected:<The [item i]s here> but was:<The [Item I]s here>
2) a shouted line keeps a pronoun contraction capitalised
   expected:<I'm sure [it i]s> but was:<I'm sure [It I]s>
```

Both are genuine: the first is the set-membership control, the second is a second
mid-line `I`-word in the same class. The predicate was restored byte-identically
(`sha256 2c54c190…`).

## Not covered

- **No device run and no Android Gradle build here** (no SDK in this environment).
  The changed file is pure JVM; both `ci/run-ci.sh` and the Gradle unit-test job
  compile it. `ci/run-ci.sh` records `android_sdk=ABSENT`, so those are **NOT
  RUN**, never reported as passing.
- **`Main St.` is still spoken "Main Saint"** — `St.` is mapped to `Saint` for
  every occurrence, so a street suffix is wrong. Disambiguating `Saint` from
  `Street` needs the following token and is a separate bounded change in
  `expandAbbreviations`, not in this function.
- **`I-95` mid-line** is lowercased to `i-95` (`THE I-95 RUNS NORTH` → `The
  i-95 runs north`), because the token is `I-95` and the set holds only the bare
  pronoun and its contractions. As the first word it is correct (`I-95 IS CLOSED`
  → `I-95 is closed`), so the defect is positional — measured, not assumed.
  Recorded, not repaired: a rule for hyphenated route numbers is a separate
  decision, and widening the pronoun set to cover them would stop `I-` prefixed
  words being ordinary words.
- **`1950 people`** still reads `19 50 people` (the year rule). That is #16's
  recorded residual and needs a real context model; it is not touched here.
