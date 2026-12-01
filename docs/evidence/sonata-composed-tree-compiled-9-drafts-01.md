# The composed tree, compiled — and the documented resolution did not compile

**Date:** 2026-12-01
**Directive:** `PORTFOLIO-WEAVER-2026-11-26-01` (selected repository: Sonata — oldest verified `last_progress_at`)
**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (default branch `feature/sonata-tts-app`)
**Supersedes:** `docs/evidence/sonata-composed-tree-execution-8-drafts-01.md` **for the current heads only** (see §2)

---

## 1. Why this record exists

`sonata-composed-tree-execution-8-drafts-01.md` closed with one narrow, named gap:

> **Remaining missing evidence is now narrow:** compile `MainActivity.kt` on the composed
> tree with the Android SDK (CI's `Build Release APK`, or `./gradlew assembleDebug`). That is
> the only surface that compiles it.

That gap was real and it was not cosmetic. `ci/scope.py` classifies
`app/src/main/kotlin/com/arkadia/sonata/MainActivity.kt` as `OUT`, so the tracked JVM harness
that produced the 585-test result **never compiles it**. The record said so, and ran a negative
control to prove the suite could not see the file. So 585 green tests said nothing about the one
file the merge actually had to resolve.

This record compiles it.

## 2. The queue is nine drafts, and two of them moved after the last measurement

The previous record measured eight drafts (#9–#16) at `2026-11-30T15:16Z`. Two branches have
new heads since then:

| PR | Branch | Head now | Head committed |
|---|---|---|---|
| #15 | `fix/normalizer-punctuation-truth-01` | `49dd2649b80ab23d1df95cc02783d866bd7d706b` | 2026-11-30T16:17:50Z |
| #16 | `fix/currency-unit-follows-amount-01` | `4537f9b5a8189774be485c491c3f1f11af608953` | 2026-12-01T05:12:58Z |

Both are later than `2026-11-30T15:16Z`. The previous record's composed tree
(`0731517b4562a8d965ea4141222f772d88b4f7ad`) therefore **does not describe the heads a reviewer
would merge today**, and this measurement's eight-way tree is a different tree
(`1aa3576e913ff75d6541d3b62de52f0bae1616c1`, 62 files, +7238 / −103). Neither number is wrong;
they are measurements of different inputs. This one is the current one.

The queue is also now **nine** drafts: #17 (this branch) is the ninth and is docs-only.

## 3. What was composed

Every branch shares base `7c4e6a64`. Merged in ascending PR order, the order the previous record
licensed ("any order after #10"):

| Step | PR | Head composed |
|---|---|---|
| 1 | #9 | `21bbcd248b14015050811449b3bb47ae3fe53ab2` |
| 2 | #10 | `f6ca2060560cfb834fa7fadcea4f122f6fea255f` |
| 3 | #11 | `60fedc623a480dfbfeb50d30388bdd8eee4f07df` |
| 4 | #12 | `c7a3e09dd8948beac81cabd205bcd1f2f5c97abd` |
| 5 | #13 | `eba24a807b7d5fd79cdf4398f0416ffc0bdf9744` |
| 6 | #14 | `1a6189cc8d0644dc6c047849ac61d7cc482af71f` |
| 7 | #15 | `49dd2649b80ab23d1df95cc02783d866bd7d706b` |
| 8 | #16 | `4537f9b5a8189774be485c491c3f1f11af608953` |
| 9 | #17 | `825470f746b5535e856765caf442728024b86940` |

Exactly one conflict, and it is the one already classified: `#9 × #10` in
`app/src/main/kotlin/com/arkadia/sonata/MainActivity.kt`. Steps 3–9 were clean.

## 4. The documented resolution did not compile

The previous record's resolution was applied unchanged, as it described it:

> union of the disjoint field blocks, and `refreshLibrary()` added above `#9`'s `keepsTicking` test

The resulting tree was `bd5eeb236c7dcb650d96fbe3410190c3d8041314` at head
`7dd150c1055362910de391d5a48e08c29edc3342`. It was pushed to
`verify/composed-9-drafts-01` (no pull request) so CI would compile it, and **it did not compile**:

```
e: .../MainActivity.kt:95:28 Expecting member declaration
e: .../MainActivity.kt:95:41 Expecting member declaration
... (lines 95-98)
FAILURE: Build failed with an exception.
* What went wrong:
Execution failed for task ':app:kspDebugKotlin'.
   > Compilation error. See log for more details
BUILD FAILED in 23s
```

Run `46604500848`. `Sonata CI` (the JVM harness) was **green on the same commit**, and the
`Instrumented tests` job failed only because the module could not compile.

### 4.1 The cause

The conflict's `/**` opener was **shared context**, so it belonged to the first side. A literal
union of the two blocks therefore emitted:

```kotlin
    private var preparingSince = 0L

     * The offline engine, built on the first save and released with the screen.
     ...
```

— a KDoc continuation with no opener, i.e. statements at class scope. "Union of the disjoint
field blocks" is the right *rule*; applied literally to the conflict region it loses the
separator between the two doc comments. That is the silent-loss shape the previous record
predicted and could not test.

### 4.2 The repair

One inserted line, in `MainActivity.kt` only:

```diff
     private var preparingSince = 0L

+    /**
      * The offline engine, built on the first save and released with the screen.
```

Composed head after the repair: `7d997ed840817c0bf12132224e8410ee52669ef3`.

## 5. The compiled result

| Check | Run | Result |
|---|---|---|
| `Sonata CI` — JVM verification (app core + narration core) | 46605002624 | **success**, `total_tests=597`, `job1_exit=0 job2_exit=0` |
| `Build Sonata APK` — Run unit tests / Lint / assembleRelease / bundleRelease / compileDebugAndroidTestKotlin / assembleDebug | 46605002624 | **success** |
| `Build Sonata APK` — Instrumented tests (API 34 emulator) | 46605002624 | **success** |

Both jobs of `Build Sonata APK` and the one job of `Sonata CI` are green on
`7d997ed840817c0bf12132224e8410ee52669ef3`; no step reports a non-success conclusion.

`total_tests=597` against 441 at the base and 585 in the previous record. The
`597 − 585 = 12` is #15's and #16's additional punctuation/currency nodes; it is not inferred from
the delta — the composed `canvas/TextNormalizer.kt` carries both `CURRENCIES` (2 occurrences) and
`normaliseCase` (2), so both sides' rules are present in the tree the harness ran.

`MainActivity.kt` compiles now. That is the specific claim the previous record could not make, and
it is the reason this record exists.

## 6. Not claimed

- **No merge, no merge order, no rebase, no draft→ready, no acceptance.** The verification branch
  `verify/composed-9-drafts-01` is a measurement surface. No pull request was opened for it.
- **Not a physical-device validation.** `Instrumented tests (API 34 emulator)` passed on an
  emulator. L3 in `docs/SONATA_KNOWN_LIMITATIONS.md` stays a blocker; emulator evidence is not
  device evidence.
- **Compiling and passing tests is not proof that the resolution preserves both sides'
  behaviour.** It proves the union is syntactically valid, that both sides' declarations are
  present, and that the existing suites pass. The `refreshLibrary()`-above-`keepsTicking()`
  choice is the previous record's decision, unchanged; nothing here re-adjudicates it.
- **Only one order was composed** (ascending). The pairwise measurement in the previous record is
  what licenses "any order after #10"; this record does not re-derive it.
- **`597` is a JVM figure.** It does not include the instrumented tests, and it does not cover the
  `OUT` sources `ci/scope.py` excludes (L14).

## 7. Next permitted action

1. Owner: merge #9, then #10 **with the §4.2 one-line repair** applied to the conflict resolution,
   then #11–#16 in any order, then #17.
2. If #15 or #16 moves again, this measurement is superseded for those heads — re-run the
   composition rather than reusing `597`.

Still not claimed: no merge, no deployment, no release, no acceptance.

## 8. CI on this record's own head — one red check, and why it is not this change

This branch's head `eb18f3a1bbdefae7564a9495a9b5bd1ba358a8c2` has **two** `Build Sonata APK`
runs, because `build-apk.yml` triggers on both `push` and `pull_request`:

| Run | Event | Result |
|---|---|---|
| 46606098956 | `pull_request` | **success** |
| 46606090749 | `push` | failure — `Run unit tests` |
| 46606090765 | `push` (`Sonata CI`) | success |

The `push` failure is **not attributable to this change**. It is
`java.io.IOException` raised inside Robolectric's `MavenArtifactFetcher`
(`HttpURLConnection`), on `FloatingOverlayServiceTest` — the runner could not fetch an Android
artifact. The identical commit passed the same job under `pull_request` minutes apart, and this
branch adds only two Markdown files. The same shape was already recorded on PR #10
(`Build Release APK (first, push)` = failure, "not attributable").

Read the `pull_request` run as this head's build evidence. A green badge without the run identity
is not evidence, in either direction.
