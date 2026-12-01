# Sonata — the eight-draft queue composes, and the stale-line conflict is still the only one

**Measured:** 2026-11-30
**Base:** `feature/sonata-tts-app` @ `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` (the repository default branch; it is not `main`)
**Measured by:** read-only composition in a detached worktree. No branch, pull request, migration or file in the repository was modified.

> **Why this record exists.** The last queue-level measurement covered **five** drafts
> (#9–#13) pairwise. The queue is now **eight** (#9–#16). Three drafts — #14, #15 and #16 —
> joined afterwards and are covered by no composition record. #15 and #16 both edit
> `canvas/TextNormalizer.kt`, which is the shape that can lose one side's change silently.
> This record measures the queue as it stands.

## Method

Two independent measurements, both from the same base commit.

1. **All 28 pairs** with `git merge-tree --write-tree <head-a> <head-b>` — no worktree, no
   commit, conflict reported by file.
2. **The eight-way tree**, merging each head in ascending PR order into a detached worktree
   of the base, with `git merge --abort` after any conflicted merge so the next merge starts
   clean. Without that abort the first conflict leaves the worktree unmerged and every later
   step re-reports the same stale conflict, which reads as seven conflicts where there is one.

Heads measured:

| PR | head |
| --- | --- |
| #9 | `21bbcd248b14015050811449b3bb47ae3fe53ab2` |
| #10 | `f6ca2060560cfb834fa7fadcea4f122f6fea255f` |
| #11 | `60fedc623a480dfbfeb50d30388bdd8eee4f07df` |
| #12 | `c7a3e09dd8948beac81cabd205bcd1f2f5c97abd` |
| #13 | `eba24a807b7d5fd79cdf4398f0416ffc0bdf9744` |
| #14 | `1a6189cc8d0644dc6c047849ac61d7cc482af71f` |
| #15 | `3e84c00be6edaa0957036152537a1a5f5d2d1e60` |
| #16 | `a0a798e49ecedaa53b9d365b5eb6027dc6a68dae` |

## 1. Pairwise — 27 of 28 clean, and the exception is the one already classified

| Result | Pairs |
| --- | --- |
| clean | **27 of 28** |
| conflict | `#9 x #10` — `app/src/main/kotlin/com/arkadia/sonata/MainActivity.kt` only |

The new pairs are all clean: `#14`, `#15` and `#16` compose with each other and with each of
`#9`–`#13`. In particular **`#15 x #16` does not conflict**, even though both edit
`canvas/TextNormalizer.kt`: `#15` changes the emphasis and slash rules and `#16` rewrites the
currency block below them. Different hunks in one file is not a conflict.

The single exception is the conflict already measured and classified: `#10` was branched
before `#9`'s `startTicker()` fix, so its line is **stale, not a competing design**.

## 2. Eight-way — clean after the one recorded resolution

| Step | Result |
| --- | --- |
| `#9` | clean |
| `#10` | **conflict** — `MainActivity.kt`, two hunks |
| `#11` `#12` `#13` `#14` `#15` `#16` | clean, in that order |

Composed tree: head `8e83139a53b766ba53fadbf9360ee98548f4d305`, tree
`9b42411748783e11f47d5a6ca24cc5d8aaf3da3b`, 60 files, +6828 / -78.

The `#10` resolution is the same one already determined, applied unchanged:

```kotlin
        settlePreparation()
        render()
        refreshLibrary()
        if (PlaybackPhasePolicy.keepsTicking(surfacePhase())) startTicker()
```

Hunk 1 (disjoint field declarations) is a union — both sides' fields, with the shared `/**`
re-opened before the second docstring. Hunk 2 keeps `#9`'s phase-policy test and takes only
`#10`'s `refreshLibrary()`.

## 3. The naive union still looks resolved and is still wrong

Keeping both sides of every hunk clears every marker and produces **two** `startTicker()`
calls at one site, one of which reverts `#9`'s fix. Reproduced independently in this pass:

| Tree | markers | `startTicker()` in `onResume()` |
| --- | ---: | ---: |
| naive union | **0** | **2** |
| the resolution above | 0 | **1** |

A zero-marker tree is not a resolved tree. This is the merge-loss shape recorded elsewhere in
this portfolio, re-measured here rather than inherited.

## 4. Nothing is lost where two drafts share a file

`#15` and `#16` both edit `TextNormalizer.kt`, so each side's change was checked by
fixed-string presence in the composed file rather than by the merge result:

| Literal | Present |
| --- | --- |
| `private val CURRENCIES = listOf(` | 1 |
| `for ((symbol, unit) in CURRENCIES) {` | 1 |
| `(?<!\\w)_([^_]+)_(?!\\w)` (`#15`, italic `_`) | 1 |
| `(?<=\\d)\\s*/\\s*(?=\\d)` (`#15`, numeric slash) | 1 |
| `t = t.replace("\$", " dollars ")` (the pre-`#16` form) | **0** — correctly removed |

Every per-draft artifact survives the composition: all **11** new test files added by the eight
drafts are present, and all **9** `docs/evidence/*.md` records are present.

## What this does and does not establish

It establishes that the eight drafts, composed in ascending PR order with the one recorded
resolution, produce a single tree containing every draft's change, and that the only textual
conflict in the queue is the one already classified.

It does **not** establish that the tree compiles or that its tests pass.

- **No JDK, no Kotlin compiler and no Android SDK exist in this environment**
  (`java -version` -> not found, `kotlinc` -> absent, `ANDROID_HOME` unset). Nothing was
  compiled, nothing was run. The previous measurement's toolchain (`kotlinc-jvm 1.9.22`,
  JRE 21) is not present here, so `ci/run-ci.sh` could not be executed on the composed tree.
- Composition is textual. A tree that merges cleanly can still fail to compile — two sides
  can each be correct and their union not be. The `TextNormalizer.kt` check above is
  presence, not semantics.
- The migration and schema surfaces are untouched by all eight drafts, so no migration-graph
  question arises here (unlike FSN's F0 composition, where it did).

## Not claimed

- No merge order, merge, rebase, closure or acceptance. Whichever order the owner merges in,
  `#10` must be reconciled with the one hunk above; the choice of *when* is the owner's.
- No device, runtime or product claim. Sonata's device gates remain unexecuted.
- No pull request was modified, reordered or closed by this measurement.

## Next permitted action

1. Owner: land `#9`, then `#10` with the one-hunk resolution, then `#11`–`#16` in any order —
   the pairwise measurement says any order after `#10` is conflict-free.
2. With a JDK present, run `./ci/run-ci.sh` on the composed tree (or on the merged default
   branch) to convert this textual result into a test result. That is the missing evidence,
   and it is the reason this record claims composition only.

## Addendum — the APK gate exists and is green at the base, which the composed tree was never put through

This branch adds one document and no source, so the CI result on it is a measurement of the
**base tree**, not of the composed one. Recorded because it bounds the limitation above.

| Run | Workflow | Conclusion |
| --- | --- | --- |
| `46436162331` (push) | Sonata CI | **success** (54 s) |
| `46436162469` (push) | Build Sonata APK | **success** (4 m 08 s) |
| `46436197050` (`pull_request`) | Build Sonata APK | **success** (4 m 19 s) |

So a working Android build gate **does** exist and is green at
`7c4e6a64e39e34685b06e2e1698cf9eb896b9720`. That makes the missing step concrete rather than
hypothetical: the composed tree has simply never been submitted to that gate. Merging the queue
in the order above, or pushing the composed tree to a scratch branch, would convert this
composition record into a build record. Neither was done here — it would have required pushing a
tree that exists only as a local measurement artefact, and that is the owner's call.
