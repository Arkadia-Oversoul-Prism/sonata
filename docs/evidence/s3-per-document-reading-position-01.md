# S3 — the reading position gets a document key

**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (`feature/sonata-tts-app`)
**Branch:** `feat/s3-per-document-reading-position-01`

> **Why this record is not a ledger section.** `docs/SONATA_IMPLEMENTATION_LEDGER.md`
> is a single append point and every Sonata slice appends to it. Five open drafts
> (#9, #10, #11, #12, #13) all appended to it from the same base, so six of the ten
> pairs conflicted on this file, and every one of those pairs also conflicted on the
> generated `ci-evidence.log`. That is a property of the two append points, not of
> any one change: five individually mergeable drafts were mutually unmergeable.
> The ledger text below is this branch's entry, moved here verbatim, and the shared
> ledger and `ci-evidence.log` are left byte-identical to the base. The entry is
> folded back into the ledger after this branch merges, when there is nothing left
> to collide with.

---

---

### 9. S3 — the reading position belongs to a document (append-only)

**Date:** 2026-11-28
**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (branch `feature/sonata-tts-app`)

#### 9.1 The defect

S3's acceptance list names **persistent reading position** and **resume after
process death** for a *library of documents*. The app had one position for one
passage: `Prefs.lastPassage` and `Prefs.lastSpokenChars` are single values. Reading
document B therefore overwrote the position in document A, and returning to A
offered nothing — indistinguishable, from the user's side, from A never having been
opened.

The rule for *whether* a stored offset may be applied was never wrong;
`ResumePoint` already decides that, and it is unchanged. What was missing is the
key: a position describes a document.

#### 9.2 The rule

`reading/ReadingPositions.kt` adds a pure, bounded, versioned store of
`ReadingPosition(documentId, offsetChars, passageLength, passageFingerprint,
recordedAt)`.

| Property | Where it is enforced |
|---|---|
| A position is keyed by document, one per document | `remember` upserts on `documentId` |
| An edited document resumes from the top | `offsetFor` requires the stored length **and** fingerprint to match the text in front of the user |
| "Nothing left worth resuming", "past the end", "not started" | delegated to `ResumePoint.offset` — not restated, so there is one authority |
| The store cannot grow without bound | newest `MAX_ENTRIES` (32) kept; eviction costs a lost place, never a wrong one |
| A deleted document leaves no position | `forget` |
| A corrupted preference cannot crash or be trusted | `decode` is total: unreadable entries are dropped, readable ones kept, unknown versions yield nothing |

`encode`/`decode` live in the same object rather than in the preference layer, so
the stored format has exactly one implementation and it is the one under test.

#### 9.3 Evidence (run in this sandbox)

A JDK and the Kotlin compiler were provisioned here (OpenJDK `21.0.13`,
kotlinc `1.9.22`, jars from `repo1.maven.org` and Google Maven), so the tracked
harness ran locally rather than only in GitHub Actions.

| Check | Command | Result |
|---|---|---|
| Harness on the base commit, before the change | `bash ci/run-ci.sh --check` | `total_tests=441`, job1/job2 exit 0 |
| Harness with the rule and its tests | `bash ci/run-ci.sh --check` | `total_tests=465`, job1/job2 exit 0 |
| New test class alone | `java … org.junit.runner.JUnitCore com.arkadia.sonata.reading.ReadingPositionsTest` | `OK (24 tests)` |
| **Negative control** — `offsetFor` made to ignore `documentId` (the pre-change global lookup) | same targeted run | `Tests run: 24, Failures: 2` — both cross-document tests |
| Implementation restored | targeted run | `OK (24 tests)` |

The 465 − 441 = 24 delta is exactly the new `ReadingPositionsTest` nodes
(`ci/scope.py` puts the new file in `MAIN` and its test in `TEST`; neither is in the
excluded set, so the delta is attributable rather than inferred).

The negative control is the load-bearing part. A test suite for this feature that
passes with a global lookup is a suite that does not test the feature; the pre-change
semantics are reproduced above and fail exactly the two nodes that name two
documents.

#### 9.4 Not claimed

- **No screen uses it yet.** `Prefs` still stores the single global passage, and
  `MainActivity` still reads it, because that screen has no document concept. This
  PR adds the rule layer and its tests; wiring the library screen to it is the next
  slice. Nothing user-facing changed, and the README's claim classification is
  unchanged by this entry.
- **Not device-validated.** Nothing here touches the Android runtime, so there is
  nothing a device could confirm beyond what the JVM tests already do.
- **The fingerprint is not cryptographic.** It stands in for "is this the same
  text?" alongside the length check. A collision would resume into the wrong place;
  storing the passage itself was rejected because it would duplicate every document
  into the preference file. The offset that is actually applied is bounded by the
  length check, and the rule that declines an uncertain resume is unchanged.
- **Migrations are untouched.** No schema change, so L11 (Room migrations untested)
  stays exactly as it was.
- **Bookmarks remain absent.** "Bookmarks or equivalent navigation" is a separate
  S3 criterion and is not addressed by this entry.

---

## Appendix — the `ci-evidence.log` this branch generated

`ci-evidence.log` is a fixed path bound to one candidate tree, so each draft
regenerating it is what collided. This is this branch's run, verbatim, kept here
instead of at the shared path. The committed `ci-evidence.log` stays at the base
bytes and is regenerated once on the merged tree.

```
=== CI EVIDENCE ===
commit_sha=7c4e6a64e39e34685b06e2e1698cf9eb896b9720
short_sha=7c4e6a6
tree_sha=d16e7ead601732eacc1090d9df6d5a8071e59b11
branch=feat/s3-per-document-reading-position-01
dirty_files=5
date_utc=2026-11-28T12:11:37Z
harness=ci/run-ci.sh (tracked in this tree)
android_sdk=ABSENT - Gradle build, lint and device tests NOT RUN

=== TOOLCHAIN ===
info: kotlinc-jvm 1.9.22 (JRE 21.0.13+9-1-deb13u2-Debian)
openjdk version "21.0.13" 2026-10-20

=== JOB 1: app core ===
=== SCOPE ===
jvm_main_sources=50
jvm_test_sources=21
excluded_sources=26
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/AndroidAudioPlayer.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/AndroidOfflineVoice.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/AndroidPlatformSynthesis.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/EngineFactory.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/FloatingOverlayService.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/MainActivity.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/Prefs.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/ProcessTextActivity.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/SonataApp.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/SpeechCommand.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/SpeechService.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/TtsEngine.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/data/RepositoryStore.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/data/SonataDatabase.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/data/SonataRepository.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/export/AppPrivateFileStore.kt
  EXCLUDED app/src/main/kotlin/com/arkadia/sonata/reliability/MediaStoreAudioExporter.kt
  EXCLUDED app/src/test/kotlin/com/arkadia/sonata/Fakes.kt
  EXCLUDED app/src/test/kotlin/com/arkadia/sonata/FloatingOverlayServiceTest.kt
  EXCLUDED app/src/test/kotlin/com/arkadia/sonata/ProcessTextHandoffTest.kt
  EXCLUDED app/src/test/kotlin/com/arkadia/sonata/SpeechCommandTest.kt
  EXCLUDED app/src/test/kotlin/com/arkadia/sonata/TtsEngineOfflineTest.kt
  EXCLUDED app/src/test/kotlin/com/arkadia/sonata/TtsEngineOnlineTest.kt
  EXCLUDED app/src/test/kotlin/com/arkadia/sonata/TtsEngineRetryTest.kt
  EXCLUDED app/src/test/kotlin/com/arkadia/sonata/VoicePreviewTest.kt
  EXCLUDED app/src/test/kotlin/com/arkadia/sonata/data/SonataRepositoryTest.kt

=== COMPILE ===
COMPILE_EXIT=0

=== TEST ===
test_classes=21
  CLASS com.arkadia.sonata.BackendConfigTest
  CLASS com.arkadia.sonata.NotificationTextTest
  CLASS com.arkadia.sonata.PlaybackStateTest
  CLASS com.arkadia.sonata.ResumePointTest
  CLASS com.arkadia.sonata.SpeechChunkerTest
  CLASS com.arkadia.sonata.SpeedStepsTest
  CLASS com.arkadia.sonata.TextLimitsTest
  CLASS com.arkadia.sonata.VoiceOfferingTest
  CLASS com.arkadia.sonata.data.LibraryRulesTest
  CLASS com.arkadia.sonata.offline.EngineTest
  CLASS com.arkadia.sonata.offline.ExportTest
  CLASS com.arkadia.sonata.offline.NarrationIntelligenceTest
  CLASS com.arkadia.sonata.offline.PlatformFallbackEngineTest
  CLASS com.arkadia.sonata.offline.PlatformSpeechModelTest
  CLASS com.arkadia.sonata.offline.ReadAlongTest
  CLASS com.arkadia.sonata.offline.ReliabilityTest
  CLASS com.arkadia.sonata.offline.TextNormalizerCaseTest
  CLASS com.arkadia.sonata.offline.TextNormalizerNumbersTest
  CLASS com.arkadia.sonata.offline.VoiceStudioTest
  CLASS com.arkadia.sonata.offline.WavReaderTest
  CLASS com.arkadia.sonata.reading.ReadingPositionsTest
JUnit version 4.13.2
Time: 0.338
OK (296 tests)

TEST_EXIT=0
RESULT=PASS
APP_CORE_EXIT=0

=== JOB 2: narration core ===
narration_core_main_sources=15
narration_core_test_sources=6
COMPILE_EXIT=0
test_classes=6
JUnit version 4.13.2
................................................................connectivityProbe: live=true elapsedMs=19
.........................................................................................................
Time: 0.619

OK (169 tests)


NARRATION_EXIT=0

SUMMARY total_tests=465 job1_exit=0 job2_exit=0
VERDICT=PASS
```
