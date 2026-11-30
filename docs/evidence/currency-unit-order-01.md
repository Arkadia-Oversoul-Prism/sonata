# Currency: the unit is spoken after the amount, not before it

**Branch:** `fix/currency-unit-follows-amount-01`
**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (`feature/sonata-tts-app`)
**Scope:** `TextNormalizer.normaliseSymbols` and its new `CURRENCIES` list only.
No other module touched.

## The defect

A currency symbol is written before its amount and spoken after it. The normaliser
substituted the unit in place:

```kotlin
t = t.replace("\$", " dollars ")
t = t.replace("\u20AC", " euros ")
t = t.replace("\u00A3", " pounds ")
t = t.replace("\u00A5", " yen ")
```

so every amount reached the engine with its unit in front. Measured on the base
tree with `TextNormalizer.clean`:

```text
in=<It costs $1,250.50 today.>   out=<It costs dollars 1250.50 today.>
in=<A fee of $5 applies.>        out=<A fee of dollars 5 applies.>
in=<It costs €1,250 today.>      out=<It costs euros 1250 today.>
in=<It costs £5 today.>          out=<It costs pounds 5 today.>
in=<It costs ¥5 today.>          out=<It costs yen 5 today.>
```

An engine reads those tokens in order, so the listener hears "dollars one
thousand two hundred fifty". The amount is present and the unit is present, which
is why the existing assertions passed — they checked that the unit was spoken
(`out.contains("dollars")`), never where.

This is a defect in `docs/SONATA_IMPLEMENTATION_LEDGER.md` entry 3, which records
`$` being added to the currency list so the amount stopped vanishing. That fix
made the amount audible and left the word order wrong. It applies to all four
symbols equally, so it is one rule and not four.

## The change

`CURRENCIES` is a single list of symbol to spoken unit, and the rule is applied to
each entry:

1. **An amount after the symbol moves in front of the unit.** The capture keeps
   the thousands separators, so `normaliseNumbers` still sees one number and
   `1,250` does not become `12 50`.
2. **A symbol with no amount keeps its unit in place**, so it is still spoken.
   Dropping the unit is the original defect; this half of the rule keeps the fix
   that made the amount audible.
3. **No trailing space before punctuation**, so `5$` followed by a full stop does
   not become `5 dollars .` — a space before the stop is spoken as a pause.

Symbols added later inherit all three, because the rule is data-driven rather than
four hand-written replacements.

## Verification

Full harness, `ci/run-ci.sh --check`, on the branch tree:

```text
commit_sha=7c4e6a64e39e34685b06e2e1698cf9eb896b9720 tree_sha=d16e7ead601732eacc1090d9df6d5a8071e59b11 dirty_files=2
hygiene: no tracked bytecode cache
job 1 app core: exit=0
job 2 narration core: exit=0
SUMMARY total_tests=445 job1_exit=0 job2_exit=0
```

Base was **441** tests. The branch is **445**: the four new nodes in
`TextNormalizerNumbersTest`. No existing test changed behaviour — one existing
test's assertion was **strengthened** from `contains("dollars")` to the exact
expected sentence, because the weak form is what let the word order through.

After the change:

```text
in=<It costs $1,250.50 today.>   out=<It costs 1250.50 dollars today.>
in=<A fee of $5 applies.>        out=<A fee of 5 dollars applies.>
in=<It costs €1,250 today.>      out=<It costs 1250 euros today.>
in=<It costs £5 today.>          out=<It costs 5 pounds today.>
in=<It costs ¥5 today.>          out=<It costs 5 yen today.>
in=<It costs 5$.>                out=<It costs 5 dollars.>
```

### Negative controls

Each half of the rule was disabled on its own, the class re-run, then the file
restored byte-identically
(`sha256 a352cc24d3b80defefc62d73e00de21e8fc8aac771f161a34367fa7843a913ed`).

**Control A — amount reordering removed** (in-place substitution restored):

```text
1) the unit is spoken after the amount, not before it
   expected:<It costs [1250 dollars].> but was:<It costs [dollars 1250].>
2) a dollar amount is spoken rather than dropped
   expected:<It costs [1250.50 dollars] today.> but was:<It costs [dollars 1250.50] today.>
3) an amount written after its symbol in a suffix form is not reordered
   expected:<It costs 5 dollars[].> but was:<It costs 5 dollars[ ].>
4) every currency speaks its unit after the amount
   expected:<It costs [1250 euros].> but was:<It costs [euros 1250].>
Tests run: 16,  Failures: 4
```

**Control B — the no-trailing-space lookahead removed:**

```text
1) an amount written after its symbol in a suffix form is not reordered
   expected:<It costs 5 dollars[].> but was:<It costs 5 dollars[ ].>
Tests run: 16,  Failures: 1
```

Restored, the class is `OK (16 tests)` and the harness is `total_tests=445`.

Two controls keep the rule from being "fixed" by disabling it: the symbol with no
amount (`Costs $ alone.` becomes `Costs dollars alone.`) and the suffix form (`5$`
becomes `5 dollars`) both still pass, so a rule that stops speaking the unit is
caught as well as one that speaks it in the wrong order.

## What is not covered

- No device run and no Android Gradle build here (no SDK in this environment).
  The changed file is pure JVM; `ci/run-ci.sh` compiles it in job 1 and the Gradle
  unit-test job compiles the same sources. Narration on a real engine is
  **UNVERIFIED**, as before.
- A currency **range** (`$5-$10`) is read as `5 dollars-10 dollars`. It was
  `dollars 5-dollars 10` before, so it is not a regression, and it is not repaired
  here — a range is a separate rule with its own acceptance criterion.
- A prefixed form (`US$5`) becomes `US5 dollars`. Also not repaired here.

## Recorded, not repaired (separate scope)

`TCP/IP` still reaches the engine as `TCP or IP`, because the word-slash rule
treats a slash between initialisms as a conjunction. It is recorded in
`docs/evidence/normalizer-punctuation-truth-01.md` (PR #15) and is unchanged by
this diff.
