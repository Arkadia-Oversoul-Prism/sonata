# Currency: a range is spoken as a range, and a prefix as part of its unit

**Branch:** `fix/currency-unit-follows-amount-01` (continuation of PR #16)
**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (`feature/sonata-tts-app`)
**Scope:** the `CURRENCIES` loop in `TextNormalizer.normaliseSymbols`, and
`TextNormalizerNumbersTest`. No other module touched.

## Why this is a continuation, not a new task

PR #16 fixed the word order for a single amount (`$1,250` → `1250 dollars`) and
recorded two shapes it deliberately left unrepaired: currency **ranges**
(`$5-$10`) and **prefixed** forms (`US$5`). This change repairs exactly those two
recorded observations. It is the remaining work #16 named for itself, so it
belongs on #16's branch rather than in a new draft.

## The defects, measured on #16's head before the change

```text
in=<It costs $5-$10 today.>      out=<It costs 5 dollars-10 dollars today.>
in=<It costs $1,250.50-$2,500.>  out=<It costs 1250.50 dollars-2500 dollars.>
in=<It costs US$5.>              out=<It costs US5 dollars.>
in=<It costs C$5 and A$5.>       out=<It costs C5 dollars and A5 dollars.>
```

Two distinct faults:

1. **A range keeps a bare hyphen between two units.** The engine reads the hyphen
   as nothing or as the word "dash": "five dollars ten dollars" or "five dollars
   dash ten dollars". A range is spoken as "to", with the unit once:
   "5 to 10 dollars".
2. **A currency prefix is glued to the number.** `US$5` reached the engine as
   `US5 dollars`, and a prefix glued to a number is read as the word "us" — the
   pronoun, not the country. The prefix belongs to the unit and is spoken after
   the amount with it: "5 US dollars".

Both follow the rule #16 already established: the amount comes before its unit.
A prefix is part of the unit.

## The repair

Two rules are added inside the existing `CURRENCIES` loop, ahead of the unchanged
single-amount rules. The existing rules are byte-identical, so every behaviour
that passed before still passes.

```kotlin
val escaped = Regex.escape(symbol)
val amount = "(\\d[\\d,]*(?:\\.\\d+)?)"
// A range repeats the symbol: "$5-$10" is "5 to 10 dollars".
t = t.replace(
    Regex(escaped + "\\s*" + amount + "\\s*-\\s*" + escaped + "\\s*" + amount)
) { m -> "${m.groupValues[1]} to ${m.groupValues[2]} $unit" }
// A currency prefix is part of the unit: "US$5" is "5 US dollars".
t = t.replace(
    Regex("(?<![A-Za-z])([A-Z]{1,3})" + escaped + "\\s*" + amount)
) { m -> "${m.groupValues[2]} ${m.groupValues[1]} $unit" }
```

The prefix rule needs an **adjacent** 1–3 letter capital prefix with a
non-letter before it, so ordinary prose before a price is untouched (control
below). It is data-driven like #16's rule: a symbol added to `CURRENCIES` inherits
both behaviours.

Measured after the change:

```text
in=<It costs $5-$10 today.>      out=<It costs 5 to 10 dollars today.>
in=<It costs $1,250.50-$2,500.>  out=<It costs 1250.50 to 2500 dollars.>
in=<It costs US$5.>              out=<It costs 5 US dollars.>
in=<It costs US$1,250.>          out=<It costs 1250 US dollars.>
in=<The price $5.>               out=<The price 5 dollars.>
```

## Evidence

`ci/run-ci.sh --check` on this tree: **`total_tests=448 job1_exit=0 job2_exit=0`**
(#16's head was 445; this adds 3 test nodes).

Two negative controls, each removing one new rule alone and leaving the other in
place:

| Rule removed | Result |
|---|---|
| range rule | `Tests run: 279, Failures: 1` — only `a currency range is spoken as a range, not as a hyphen` |
| prefix rule | `Tests run: 279, Failures: 1` — only `a currency prefix is spoken with its unit, not glued to the number` |

The source file was restored byte-identically after each control
(`git diff --stat` returns only the intended two files).

## Recorded, not repaired (separate scope)

`$2,000` alone is read as `20 hundred dollars`, because `normaliseNumbers` treats
any `20xx` as a year (`20[0-9]{2}` → `20 hundred`). That is a pre-existing
`normaliseNumbers` behaviour, unrelated to the currency rule; changing it would
alter every four-digit quantity in the 2000–2099 window and is a separate
decision. It is recorded here so the range test uses a non-year amount
(`$2,500`) and does not silently depend on it.

## Not run

The Android Gradle build, lint and instrumented device tests need the Android SDK
and a physical device. Neither exists here, so they are **NOT RUN**, never
reported as passing.
