# WavReader — a corrupt chunk header must be a refusal, not an exception

**Branch:** `fix/wav-reader-corrupt-chunk-robustness-01`
**Base:** `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (`feature/sonata-tts-app`)
**Scope:** `WavReader.parse` only. No other module touched.

## The defect

`WavReader` states its own contract in its header comment:

> Returns null for anything it cannot parse rather than throwing: a truncated or
> foreign file is a real state, and the caller reports it as a failure instead of
> crashing on it.

The chunk walk reads each chunk's declared size straight out of the file and adds
it to the body offset as an `Int`:

```kotlin
pos = body + size + (size and 1)
```

A declared size of `0x7FFFFFF0` is a legal little-endian int. Added to the body
offset (`20`) it wraps past `Int.MAX_VALUE` and resumes the walk at
**-2147483644**. The loop condition `pos + 8 <= wav.size` is then *true*, and
`ascii()` indexes the array with the negative offset, because its bounds check
only tested the upper bound.

Measured on the base tree, with the new test class:

```text
1) a chunk size that overflows the file returns null instead of throwing
java.lang.ArrayIndexOutOfBoundsException: Index -2147483644 out of bounds for length 20
2) a chunk size that overflows before the data chunk still yields no audio
java.lang.ArrayIndexOutOfBoundsException: Index -2147483644 out of bounds for length 56
Tests run: 4,  Failures: 2
```

## Why it matters

The producer of this file is the platform `TextToSpeech` engine
(`synthesizeToFile`), and the consumer is `PlatformSpeechModel`, the offline
fallback tier. That tier's job is to turn a bad file into something the user can
see and act on. An exception escaping `parse` reaches the UI as a crash, not as
the "this narration failed, retry or discard" state the product promises.

This is the S1 acceptance requirement *"malformed/empty audio ... produce a safe,
user-visible fallback/error"*, violated at the parser.

## The change

Two behaviour changes, both in `WavReader`:

1. The walk advances in `Long` and stops (`break`) at the first chunk it cannot
   step over, instead of wrapping to a negative offset. A chunk whose size
   overflows is **not** resynchronised onto: the walk cannot know where a corrupt
   chunk ended, so guessing would risk reading metadata as audio.
2. `ascii()` refuses a negative offset as well as an out-of-range end, so the
   helper is total for any `Int` offset.

Truncation tolerance is unchanged: a `data` chunk whose declared size runs past
the end still yields the bytes that are present.

## Verification

Harness: `ci/run-ci.sh` (the tracked entrypoint, the same one CI runs), JDK 17 +
Kotlin 1.9.22, pinned jars.

| Tree | Job 1 (app core) | Job 2 (narration core) | Verdict |
|---|---|---|---|
| base `7c4e6a64` | 272 tests, PASS | 169 tests, PASS | PASS (441 total) |
| base + new tests only | 276 run, **2 failures** | 169, PASS | FAIL |
| base + new tests + fix | **276 tests, PASS** | 169 tests, PASS | **PASS (445 total)** |

`+4` tests is exactly the new class: `test_classes` moves 20 -> 21 and job 1 moves
272 -> 276. No other test node changes.

### Negative and positive controls

The same builder produces the corrupt files and the well-formed ones, so the
failure cannot be an artefact of the fixture:

- `a chunk size that overflows the file returns null instead of throwing` - fails
  before the fix (the exception above), passes after.
- `a chunk size that overflows before the data chunk still yields no audio` -
  proves the walk does not resynchronise onto a valid `fmt`/`data` pair hidden
  behind a corrupt header.
- `a foreign LIST chunk before fmt and data is skipped, not read as audio` -
  positive control: the walk still works for a real foreign chunk (passes before
  and after).
- `a data chunk shorter than declared keeps the bytes that are there` - positive
  control: truncation tolerance is preserved (passes before and after).

## Not run

- Android Gradle build, lint and the instrumented suite: no Android SDK in this
  environment. Not claimed.
- Physical-device validation: no device. Not claimed. The defect and the fix are
  both JVM-level and need no device.

## Limitations

The overflow case is adversarial rather than something a healthy platform engine
emits. It is repaired because the module's stated contract is a total function,
and because a crash is the one failure mode the caller cannot report.

No merge, deploy or release is performed or claimed by this change.
