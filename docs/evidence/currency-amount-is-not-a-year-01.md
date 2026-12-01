# A quantity is not a year: the year rule no longer reads a price as a date

**Branch:** `fix/currency-unit-follows-amount-01` (continuation of PR #16)
**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (`feature/sonata-tts-app`)
**Head at the time of writing:** `a0a798e49ecedaa53b9d365b5eb6027dc6a68dae`
**Scope:** the year rule in `TextNormalizer.normaliseNumbers`, and
`TextNormalizerNumbersTest`. No other module touched.

## Why this is a continuation, not a new task

The currency work recorded this observation and deliberately left it unrepaired.
`currency-range-and-prefix-01.md` closed with:

> `$2,000` → `20 hundred dollars` is pre-existing `normaliseNumbers` (year rule)

That is a recorded, owned observation on #16, so the repair belongs on #16's
branch. Opening a tenth Sonata draft for it would be the accumulation the
directive forbids.

## The defect, measured on #16's head before the change

```text
in=<It costs $2,000.>          out=<It costs 20 hundred dollars.>
in=<1,950 units shipped.>      out=<19 50 units shipped.>
in=<2,099 members.>            out=<20 99 members.>
in=<It costs $2000.>           out=<It costs 20 hundred dollars.>
```

Two faults behind one shape, and the first is an **ordering** fault rather than
a pattern fault:

1. **The year rule ran after the thousands separators were stripped.** A year is
   never written with a thousands separator, so `2,000` is a quantity and `2000`
   alone is a year. Stripping the separators first erased that distinction: by
   the time the year rule ran, `2,000` and `2000` were the same string, and the
   rule split it as "20 hundred". Every comma-written quantity in 1900–2099 was
   affected, not only money — `1,950 units` and `2,099 members` were mangled the
   same way.
2. **A currency amount written without a separator had nothing to warn the rule.**
   `$2000` reaches the rule as `2000 dollars`. A currency amount is never a year,
   and `normaliseSymbols` runs first, so the unit word is already present and is
   a reliable signal.

## The repair

Two changes, both inside the year rule:

- **Order.** The year rule now runs *before* the separator strip, so a
  separator-marked number never reaches it as a bare four-digit run.
- **A currency guard.** The rule does not fire when the four-digit run is
  followed by a currency unit word the normaliser itself emits
  (`dollars|euros|pounds|yen`). The guard is deliberately limited to those four
  words: a general "followed by a word" guard would stop year detection
  altogether (`in 2026 the …` is a word too).

The bounded 1900–2099 window and the `(?<![\d.])` / `(?![\d.])` guards are
unchanged, so `3.2026` and `12026` behave exactly as before.

## After the change

```text
in=<It costs $2,000.>          out=<It costs 2000 dollars.>
in=<It costs $2000.>           out=<It costs 2000 dollars.>
in=<1,950 units shipped.>      out=<1950 units shipped.>
in=<2,099 members.>            out=<2099 members.>
in=<In 2026 we shipped.>       out=<In 20 26 we shipped.>      (unchanged)
in=<2000>                      out=<20 hundred>                (unchanged)
in=<1900>                      out=<19 hundred>                (unchanged)
in=<1999>                      out=<19 99>                     (unchanged)
in=<3.2026>                    out=<3.2026>                    (unchanged)
in=<12026>                     out=<12026>                     (unchanged)
```

## Tests

`ci/run-ci.sh --check` on the branch: **448 → 451 tests, both jobs exit 0**
(+3 new nodes). Baseline `448` at `a0a798e` was re-measured this pulse, not
inherited.

Three tests added to `TextNormalizerNumbersTest`:

| Test | What it binds |
|---|---|
| `a separator-marked quantity is not read as a year` | `1,950 units` / `2,099 members` |
| `a currency amount is not read as a year` | `$2,000`, `$2000`, `1,250.50 dollars` |
| `a bare year is still split, with or without a unit nearby` | **the control**: `2026`, `2000`, `1900`, `1999` still split |

The third test is the one that keeps the repair from being "stop splitting
years". Without it the first two would pass on a rule that had simply been
disabled.

## Negative controls

Each half of the repair was reverted alone, compiled and run against the same
test class; the source was restored byte-identically afterwards
(`sha256 5ad319be044ae865bdb769baf27995130eafd2c1df261716d685e1999568edcb`).

| Control | Reverted | Result |
|---|---|---|
| 1 | the ordering (separators stripped before the year rule, guard kept) | **1 failure** — `a separator-marked quantity is not read as a year`; the `$2000` node still passes, because the guard alone protects it |
| 2 | the currency-unit guard (ordering kept) | **1 failure** — `a currency amount is not read as a year`; the comma-written quantities still pass, because the ordering alone protects them |

Both halves are load-bearing and each has its own discriminating node. Neither
control reddens the bare-year test, which is what distinguishes "the guard fires
in the wrong place" from "the rule was disabled".

## Not done, deliberately

- **Android Gradle build, lint and instrumented tests were NOT RUN** — no Android
  SDK in this environment. They are CI's to run; they are not reported as passing.
- **No physical-device claim.** A JVM harness result is evidence about the tree,
  not about a device.
- **`2000 people` (a bare, unseparated, non-currency quantity in 1900–2099) is
  still read "20 hundred people".** It is recorded here and **not** repaired: the
  only signal that separates it from a year is the following word, and a general
  word guard would stop year detection. Fixing it needs a real quantity-versus-year
  context model, which is a larger change than this continuation.
