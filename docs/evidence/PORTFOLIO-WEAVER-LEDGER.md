# Portfolio Weaver Ledger — `PORTFOLIO-WEAVER-2026-11-26-01`

**Reconstruction aid, not an authority source.** Live GitHub state outranks every row below. When
this file and the live repository disagree, the live repository is correct and this file is stale.

**Pulse:** 2026-12-01T08:06Z → 2026-12-01T08:40Z
**Ledger schema:** `arkadia.portfolio-ledger/1.0`

## 1. Repository records

### R1 — Arkadia

| Field | Value |
|---|---|
| Repository | `Arkadia-Oversoul-Prism/Arkadia` |
| Canonical branch | `main` |
| Base SHA | `2790f3f7cee496e5d87ec2ac255166c2d2c1b71e` |
| Active trajectory | Governed engineering + residual recovery + open-PR reconciliation |
| Current phase | Residual recovery (R482 / R572 / R499) — **revalidated, see §2** |
| Last verified progress | 2026-11-30T18:14:33Z (`2790f3f7`) |
| Last execution | 2026-11-30T18:14:33Z |
| Open PRs | **68** |
| Blockers | Open-PR accumulation; merge execution is human-only (GOV-03/GOV-04) |
| Next legal action | One bounded PR reconciliation (see §4) |

### R2 — Sonata

| Field | Value |
|---|---|
| Repository | `Arkadia-Oversoul-Prism/sonata` |
| Canonical branch | `feature/sonata-tts-app` (**not** `main`) |
| Base SHA | `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` |
| Active trajectory | Bounded recursive evolution (Issue #1), phases S0–S7 |
| Current phase | S0 complete; S1/S3/S4 partial (9 drafts); **S2 and S5–S7 not started / blocked** |
| Last verified progress | 2026-12-01T05:13:20Z (#16) |
| Last execution | 2026-12-01T08:40Z (this pulse) |
| Open PRs | **9** (all drafts, all `MERGEABLE/CLEAN`, 0 reviews) |
| Blockers | S2 (neural voice) blocked on a bundled model + licence decision; merge execution human-only; no JDK/Android SDK in this sandbox |
| Next legal action | Human merges the queue in the §5 order; next code slice is S3 wiring (see §4) |

### R3 — Family Safety Network

| Field | Value |
|---|---|
| Repository | `Arkadia-Oversoul-Prism/family-safety-network` |
| Canonical branch | `main` |
| Base SHA | `18c729735fd428622ea70b76571aa38e518a9774` |
| Active trajectory | F0–F6 (integration/CI, security, privacy, device acceptance, deployment boundary, product, pilot) |
| Current phase | F0/F1 remediation open across 16 drafts |
| Last verified progress | 2026-12-01T06:13:12Z (#16) |
| Last execution | *(not executed this pulse — not selected)* |
| Open PRs | **16** (all drafts) |
| Blockers | Merge execution human-only; F2 consent/retention decisions are `HUMAN_DECISION_REQUIRED` |
| Next legal action | Human review of the 16 drafts; then F2 privacy gates |

## 2. Fairness selection (recomputed from live evidence)

Policy: oldest verified `last_progress_at` among repositories with a legal unblocked task.

| Repository | Last progress (max of default-branch commit, newest PR update) |
|---|---|
| Arkadia | 2026-12-01T08:05:58Z (#733) |
| Family Safety Network | 2026-12-01T06:13:12Z (#16) |
| **Sonata** | **2026-12-01T05:13:20Z (#16)** ← oldest |

**Selected: Sonata.** (Arkadia's default-branch commit alone is older, but its PR activity is the
newest in the portfolio, so `last_progress_at` — not the commit date — is the correct input.)

## 3. Task record — this pulse

| Field | Value |
|---|---|
| Task ID | `SONATA-S0-COMPOSED-TREE-COMPILED-01` |
| Originating directive | `PORTFOLIO-WEAVER-2026-11-26-01` §6, and PR #17's own "Next permitted action" |
| Missing behaviour (evidence) | The nine-draft composed tree had never been **compiled**; `ci/scope.py` excludes `MainActivity.kt`, so the JVM harness cannot see the one conflicted file |
| Acceptance criteria | The composed tree builds and its suites pass on the exact current heads |
| Base SHA | `7c4e6a64e39e34685b06e2e1698cf9eb896b9720` |
| Composed head (pre-repair) | `7dd150c1055362910de391d5a48e08c29edc3342` — **compile failure** |
| Composed head (repaired) | `7d997ed840817c0bf12132224e8410ee52669ef3` — **all jobs green** |
| Changed files | 1 (`MainActivity.kt`, +1 line) in the verification branch; 1 evidence doc in PR #17 |
| Tests executed | `Sonata CI` JVM `total_tests=597`; `Build Sonata APK` unit tests + lint + assembleRelease + bundleRelease + compileDebugAndroidTestKotlin + assembleDebug; instrumented tests (API 34 emulator) |
| Tests not executed | Physical-device validation (no device); `OUT` sources per `ci/scope.py` (L14) |
| Evidence | `docs/evidence/sonata-composed-tree-compiled-9-drafts-01.md`; runs `46604500848`, `46605002624` |
| PR state | Continuation of PR #17 (no new PR) |
| Review state | `reviewDecision = none`, 0 reviews |
| Merge eligibility | **NOT CLAIMED** — human authority |
| Remaining work | Human merge of the queue; S3 wiring; S2 model decision |
| Next action | See §5 |

## 4. Observations recorded, not executed

- **Sonata S3 has a reachable-only-in-tests component.** `ReadingPositions` (#13) is a pure object
  with no caller in `app/src/main`, and no `Prefs`/`SharedPreferences` binding — so "persist across
  process death" is a tested format, not a wired behaviour. This is the same
  "constructible but unreachable" class #10 repaired for `EngineFactory`. Wiring it touches
  `MainActivity.kt` and `Prefs.kt`, both already contested (#9/#10), so it needs its own bounded
  slice after the queue lands. **Proposed, not performed.**
- **Sonata S2 is blocked, not pending.** `README.md` states there is no bundled model, no inference
  runtime and no JNI bridge. A model choice (Kokoro-82M / Piper-VITS) is a licence and size
  decision — `HUMAN_DECISION_REQUIRED`.
- **Arkadia carries 68 open PRs.** The directive asks for verified consolidation, not bulk closure.
  This is a full-pulse task on its own and was not attempted inside this pulse.
- **No canonical ledger file existed** in any of the three repositories before this one. This file
  is the first. Its home (sonata vs Arkadia `docs/control-plane/`) is a sovereign decision; it was
  kept in the selected repository's evidence tree so one pulse produced one reviewable unit.

## 5. Next legal task

**Sonata:** nothing further is legal for an agent until the queue is merged or moved. The
composition measurement is current as of the heads in §3; if #15 or #16 moves again it is
superseded and must be re-run rather than reused.

**Then:** the next agent-eligible Sonata slice is **S3 wiring** (make `ReadingPositions` reachable
and persisted per document), scoped to a fresh branch after the queue lands.

**Arkadia:** the open-PR reconciliation is the largest outstanding trajectory item and is the
natural next pulse if Sonata is blocked.
