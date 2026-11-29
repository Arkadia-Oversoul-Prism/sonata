# S4 — empty audio is not stored audio

**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (`feature/sonata-tts-app`)
**Branch:** `fix/engine-empty-audio-truth-01`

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

### 9. S4 — empty audio is not stored audio (append-only)

**Date:** 2026-11-28
**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (branch `fix/engine-empty-audio-truth-01`, PR #11)

#### 9.1 The defect

`OfflineEngine` has two completion paths, `narrate` and `retry`, and the rule
"a `Success` with no samples is a failure" was written in one of them. `retry`
had no such check.

A model returning `Success(pcm = ByteArray(0))` therefore reached
`WavWriter.wrap`, which returns a 44-byte header-only WAV (no exception — the
`require` calls guard the sample rate, channels and bit depth, not the payload).
`completeNarration` accepted `GENERATING -> COMPLETE`, and
`LibraryRules.isPlayable` answered `true`, because it asks only for `COMPLETE`
plus a non-blank `audioPath`.

Measured on the base tree by driving `retry` with an empty buffer:

```
outcome        = Success
row.status     = COMPLETE
row.audioPath  = <tmp>/1.wav
store.allIds() = [1]
bytesFor(1)    = 44
isPlayable     = true
```

That is a false claim of stored audio. It contradicts this ledger's own §3
ordering rule — *"A failure at any point after step 2 leaves the row `FAILED`
with a reason, never `COMPLETE`"* — and it is S4's acceptance criterion
*"No false claim of stored audio when none exists"*.

#### 9.2 The repair

The refusal is stated once, in `OfflineEngine.refuseEmptyAudio`, and both paths
call it. The distinct message each path emits when the *transition* is refused
is unchanged: those are different situations and collapsing them would lose
information.

After the repair the same measurement reads `Failure`, `FAILED`,
`audioPath = null`, `store.allIds() = []`, `isPlayable = false`.

#### 9.3 Evidence (run in this sandbox)

Toolchain as in §8.3: Temurin `17.0.21.1`, kotlinc `1.9.24`, the same jar set.
`ci-evidence.log` was regenerated and is committed with the change.

| Check | Command | Result |
|---|---|---|
| Baseline, unmodified `7c4e6a64` | `bash ci/run-ci.sh --check` | `total_tests=441`, job1/job2 exit 0 |
| Two tests added, **repair absent** | `bash ci/run-ci.sh --check` | job1 exit **1**; `retry refuses…` fails at `assertTrue(outcome is Failure)` |
| Repair applied | `bash ci/run-ci.sh --check` | `total_tests=443`, job1/job2 exit 0 |
| **Negative control** — `if (true) return null` at the rule's definition | `bash ci/run-ci.sh` | `Tests run: 274, Failures: 2` — exactly the two new nodes |
| Rule restored | `sha256sum OfflineEngine.kt` | `77dd8f4d…`, identical to the repaired file |

The 441 -> 443 delta is exactly the two new nodes. The negative control disables
the behaviour at its **definition** rather than at a call site, so both paths are
exercised rather than one.

#### 9.4 Not claimed

- **Not device-validated**, and no Gradle or Android SDK build was run. The
  harness is pure JVM; `android_sdk=ABSENT` is recorded in `ci-evidence.log`.
- **`retry` has no production caller yet.** `grep -rn '\.retry(' app/src/main/kotlin`
  returns nothing, so this is a boundary repaired before the recovery UI is wired
  to it. It is not a user-visible fix today.
- **No neural model, no voice-quality change.** L1 and L4 in
  `SONATA_KNOWN_LIMITATIONS.md` stand as written; the voice is still the platform
  engine's.

#### 9.5 Next deterministic task

S2 — a natural offline neural voice — remains unstarted and is the next unowned
slice. The `engine/` package already carries the compatibility gate
(`ModelCompatibility`, `BundledModels`, `DeviceProfile`) and no model file, so the
first real step is a bundled licensed model plus a device measurement, not more
policy code. PRs #9 (S1 service lifecycle) and #10 (screen reaches the engine)
are CI-green drafts awaiting human review and must not be duplicated.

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
branch=fix/engine-empty-audio-truth-01
dirty_files=3
date_utc=2026-11-28T01:19:15Z
harness=ci/run-ci.sh (tracked in this tree)
android_sdk=ABSENT - Gradle build, lint and device tests NOT RUN

=== TOOLCHAIN ===
info: kotlinc-jvm 1.9.24 (JRE 17.0.21.1+2)
openjdk version "17.0.21.1" 2026-11-17

=== JOB 1: app core ===
=== SCOPE ===
jvm_main_sources=49
jvm_test_sources=20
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
test_classes=20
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
JUnit version 4.13.2
Time: 0.287
OK (274 tests)

TEST_EXIT=0
RESULT=PASS
APP_CORE_EXIT=0

=== JOB 2: narration core ===
narration_core_main_sources=15
narration_core_test_sources=6
COMPILE_EXIT=0
test_classes=6
JUnit version 4.13.2
................................................................connectivityProbe: live=true elapsedMs=20
.........................................................................................................
Time: 0.639

OK (169 tests)


NARRATION_EXIT=0

SUMMARY total_tests=443 job1_exit=0 job2_exit=0
VERDICT=PASS
```
