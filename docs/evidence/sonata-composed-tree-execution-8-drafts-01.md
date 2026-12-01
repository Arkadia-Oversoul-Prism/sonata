# The eight-draft composed tree, executed

**Date:** 2026-11-30T15:10Z–15:16Z
**Directive:** `PORTFOLIO-WEAVER-2026-11-26-01` §4.2 (continue existing work), §6 S0/S1
**Owner:** PR #17 — this record executes the step that PR #17 named as its own
missing evidence: *"With a JDK present, run `./ci/run-ci.sh` on the composed tree
to convert this textual result into a test result."*
**Base:** `feature/sonata-tts-app` @ `7c4e6a64e39e34685b06e2e1698cf9eb896b9720`
(the repository default; it is not `main`)

No source file, test, workflow or configuration is changed by this record. It is
one evidence file.

---

## 1. Toolchain, provisioned without root

PR #17 recorded "no JDK, no Kotlin compiler" as its limitation. The harness needs
both, and the toolchain is reproducible without root or apt:

| Component | Source | Verified |
|---|---|---|
| JDK 21 | `api.adoptium.net/v3/binary/latest/21/ga/linux/x64/jdk/hotspot/normal/eclipse` (207,869,899 B, extracted to `/tmp/jdk-21.0.13.1+2`) | `java -version` → `21.0.13.1+2-LTS` |
| Kotlin 1.9.22 | `github.com/JetBrains/kotlin/releases/download/v1.9.22/kotlin-compiler-1.9.22.zip` (91,026,092 B; extracted with Python — `unzip` is absent) | `kotlinc -version` → `kotlinc-jvm 1.9.22 (JRE 21.0.13.1+2-LTS)` |
| 7 classpath jars | `repo1.maven.org` | every jar starts `PK` |
| `room-common-2.6.1.jar`, `annotation-1.7.1.jar` | **`dl.google.com/dl/android/maven2`** | every jar starts `PK` |

**Correction to the toolchain note carried in the Arkadia portfolio ledger.**
That note said the jars come from `repo1.maven.org`. Two of the nine do not:
`androidx/room/room-common/2.6.1` and `androidx/annotation/annotation-jvm/1.7.1`
return **HTTP 404** from Maven Central and are served only by Google's Maven
repository. A `curl` loop that ignores the failure leaves two missing jars, and
the harness's own preflight then reports `RESULT=TOOLCHAIN_BROKEN` — correctly,
because it refuses to call a broken toolchain a code failure.

`KOTLINC`, `LIB` and `STD` are env-overridable in `ci/run-ci.sh`, so `/opt/tools`
is not required.

---

## 2. Baseline, re-measured

| Tree | job 1 app core | job 2 narration core | Total | Exit |
|---|---|---:|---:|---|
| `7c4e6a6` (base) | 272 tests / 20 classes | 169 tests / 6 classes | **441** | 0 / 0 |

This reproduces the 441 recorded by PR #15, #16 and #17. It was re-measured in
this environment rather than inherited.

---

## 3. Composition, with the one conflict resolved as PR #17 specified

Eight heads, ascending: `#9 21bbcd2`, `#10 f6ca206`, `#11 60fedc6`,
`#12 c7a3e09`, `#13 eba24a8`, `#14 1a6189c`, `#15 3e84c00`, `#16 a0a798e`.

Seven merge clean. `#10` × `#9` conflicts on **`MainActivity.kt` only**, in the
two hunks PR #17 already classified:

1. **Field block** — `#9` adds the read-outcome facts
   (`readPreparing`, `readCompleted`, `readFailure`, `preparingSince`); `#10`
   adds the library/save fields (`narrationEngine`, `saveScope`,
   `savingNarration`, `libraryStore`, `libraryPlayer`, `libraryScope`,
   `unplayablePaths`). The blocks are disjoint → **union, both sides kept.**
2. **`onResume()` tail** — `#9` guards the ticker with
   `PlaybackPhasePolicy.keepsTicking(surfacePhase())`; `#10` calls
   `refreshLibrary()` and then guards with `speechService?.isPlaying == true ||
   speechService?.isPaused == true`. `#10`'s line is the stale form that `#9`
   supersedes, so the resolution keeps **`refreshLibrary()` plus `#9`'s
   `keepsTicking` guard** and drops the superseded predicate.

**Composed tree:** head `8ce4bcb008ac641415952af2c385b3780b13651b`, tree
`0731517b4562a8d965ea4141222f772d88b4f7ad`, **60 files, +6826 / −78**, 33 added.

PR #17 recorded +6828 / −78 for its own resolution. The two-line difference is
real and is not reconciled here: PR #17's composed tree (`9b424117…`) was a local
artifact and was never pushed, so its exact bytes cannot be recovered. This
record describes **this** resolution, and its tree hash is the one to reproduce.

---

## 4. Result — the composed tree compiles and passes

| Tree | job 1 | job 2 | Total | Exit |
|---|---|---:|---:|---|
| `7c4e6a6` (base) | 272 / 20 classes | 169 / 6 classes | 441 | 0 / 0 |
| composed `8ce4bcb` | **398 / 30 classes** | **187 / 11 classes** | **585** | **0 / 0** |

**+144 tests and +15 test classes over the base, 0 failures, both jobs exit 0.**

Every new class contributed by the eight drafts is present in the run:

`PlaybackPhaseTest` (#9), `LibraryPresenterTest` + `NarrationPresenterTest`
(#10), `EngineTest` (#11), `DocumentImportTest` (#12), `ReadingPositionsTest`
(#13), `WavReaderRobustnessTest` (#14), `TextNormalizerPunctuationTest` (#15),
`TextNormalizerNumbersTest` (#16) — plus the pre-existing
`TextNormalizerCaseTest`, which still runs.

That includes the composition PR #17 identified as the risky one: `#15` and
`#16` both edit `canvas/TextNormalizer.kt`, and that file **is** in the harness
scope, so its tests execute on the composed tree.

---

## 5. What this does NOT verify — measured, with a negative control

`ci/scope.py` excludes Android-dependent sources from job 1. On the composed
tree it reports **57 MAIN / 26 OUT / 30 TEST**, and the conflicted file is one of
the 26 excluded:

```
OUT  app/src/main/kotlin/com/arkadia/sonata/MainActivity.kt
```

**Negative control.** `#9`'s four read-outcome fields were deleted from the
composed `MainActivity.kt` — the exact loss the merge could have produced — and
the harness was re-run:

```
job 1 app core: exit=0
job 2 narration core: exit=0
SUMMARY total_tests=585 job1_exit=0 job2_exit=0
```

**585 pass, exit 0, with the fields gone.** The suite cannot see the file. So:

- The 585-pass result is evidence about the **JVM-compilable** composed tree.
- It is **not** evidence that the `MainActivity.kt` resolution compiles, and not
  evidence that the resolution preserves either side's behaviour.
- The only surface that compiles `MainActivity.kt` is the Android Gradle build
  (`assembleDebug` / the CI job `Build Release APK`), which needs the Android
  SDK. It is not present here.

Recording this rather than letting 585 green tests imply more than they measured
is the point of the control: a harness that cannot distinguish "resolved" from
"half-merged" in the one file that conflicted must not be cited as if it had.

---

## 6. Checks run

| Check | Result |
|---|---|
| `ci/run-ci.sh --check` on base `7c4e6a6` | 441 tests, exit 0 / 0 |
| `git merge` of `#9`–`#16` ascending, one resolution | 1 conflicted file (`MainActivity.kt`), 0 conflict markers left |
| `ci/run-ci.sh --check` on composed `8ce4bcb` | **585 tests, exit 0 / 0** |
| `python3 ci/scope.py` on composed tree | 57 MAIN / 26 OUT / 30 TEST |
| Negative control (fields removed from `MainActivity.kt`) | still 585 / exit 0 → file out of scope |

## 7. Not run, and not claimed

- **Not run:** the Android Gradle build, `lint`, and the instrumented emulator
  tests (no Android SDK in this environment). `MainActivity.kt` is therefore
  unverified, as §5 measures.
- **Not run:** the eight-way composition in any order other than ascending.
- **Not claimed:** no merge, no merge order, no rebase, no draft converted to
  ready, no acceptance, no device claim, no release. Sonata merge remains
  human-only under the active contract.

## 8. Next permitted action

1. Owner: the merge order is still `#9`, then `#10` with the §3 resolution, then
   `#11`–`#16` in any order.
2. The remaining missing evidence is now narrow and named: **compile
   `MainActivity.kt` on the composed tree with the Android SDK** (CI's
   `Build Release APK` job on a composed branch, or `./gradlew assembleDebug`
   where the SDK exists). That is the only check that can turn §3's resolution
   from a documented decision into a verified one.
