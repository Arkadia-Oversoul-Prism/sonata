package ai.sonata.validation

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * The reading screen must actually use the playback-phase contract.
 *
 * A correct decision object that nothing calls is the defect one level down: every
 * unit test of the policy passes while the screen keeps showing "Ready" for a read
 * that has finished.
 *
 * This lives in the narration-core module rather than beside the policy on purpose.
 * The app module's JVM job derives its scope from class references and excludes any
 * file that names an Android-bound class — including inside a string — so a guard
 * that has to name the screen cannot run there. This module is compiled in full, and
 * its working directory is the module root, which is why the candidates below reach
 * up into `app/`.
 */
class PlaybackPhaseWiringTest {

    @Test
    fun `the reading screen decides its phase with the policy`() {
        val source = readingScreenSource()
        assertEquals(emptyList<String>(), wiringDefects(source))
    }

    @Test
    fun `the reading screen resumes with the phase policy, not a playing flag`() {
        val resumed = activityOnResume(readingScreenSource())
        assertEquals(emptyList<String>(), resumeDefects(resumed))
    }

    @Test
    fun `the wiring guard detects the pre-repair screen`() {
        // Negative control on the real file: strip the wiring back to the shape the
        // screen had before this change, and the same predicate must report it.
        val stripped = readingScreenSource()
            .replace("PlaybackPhasePolicy.decide(", "when {")
            .replace("PlaybackPhase.COMPLETED ->", "")
            .replace("PlaybackPhase.FAILED ->", "")
        assertEquals(
            listOf(
                "the screen does not consult PlaybackPhasePolicy",
                "the screen does not render PlaybackPhase.COMPLETED",
                "the screen does not render PlaybackPhase.FAILED",
            ),
            wiringDefects(stripped),
        )
    }

    @Test
    fun `the resume guard detects the pre-S1 onResume that PR 10 also edits`() {
        // Negative control on the real file. `docs/evidence/s1-tier-truth-001.md`
        // section 14.5 records that the only textual conflict between this branch and
        // the S4 draft (PR #10) is this method, and that resolving it by taking S4's
        // line verbatim silently reverts both S1 facts. Nothing detected that, so a
        // resolver could satisfy every other guard and still lose the fix.
        val reverted = activityOnResume(readingScreenSource())
            .replace("        settlePreparation()\n", "")
            .replace(
                "if (PlaybackPhasePolicy.keepsTicking(surfacePhase())) startTicker()",
                "if (speechService?.isPlaying == true || speechService?.isPaused == true) startTicker()",
            )
        assertEquals(
            listOf(
                "the screen resumes its ticker without consulting PlaybackPhasePolicy.keepsTicking",
                "the screen does not settle an elapsed preparation when it resumes",
            ),
            resumeDefects(reverted),
        )
    }

    private fun wiringDefects(source: String): List<String> = buildList {
        if (!source.contains("PlaybackPhasePolicy.decide(")) {
            add("the screen does not consult PlaybackPhasePolicy")
        }
        if (!source.contains("PlaybackPhase.COMPLETED")) {
            add("the screen does not render PlaybackPhase.COMPLETED")
        }
        if (!source.contains("PlaybackPhase.FAILED")) {
            add("the screen does not render PlaybackPhase.FAILED")
        }
    }

    /**
     * A read that is preparing must survive the screen going away and coming back.
     *
     * `PREPARING` keeps the ticker (that is what makes the phase observable), and a wait
     * that elapsed while the screen was away has no tick to be noticed on, so it is
     * settled before the first paint. Both facts live in `onResume` and neither is
     * covered by the policy tests: the policy can be correct while the screen stops
     * asking it.
     */
    private fun resumeDefects(resumed: String): List<String> = buildList {
        if (!resumed.contains("PlaybackPhasePolicy.keepsTicking(")) {
            add("the screen resumes its ticker without consulting PlaybackPhasePolicy.keepsTicking")
        }
        if (!resumed.contains("settlePreparation()")) {
            add("the screen does not settle an elapsed preparation when it resumes")
        }
    }

    /**
     * The Activity's `onResume`, not the bound client's one-line override.
     *
     * Both are named `onResume`; only the Activity's calls `super.onResume()`, and only
     * the Activity's decides whether the ticker runs. Anchoring on `super.onResume()`
     * keeps the guard pointing at one method rather than the first textual match.
     */
    private fun activityOnResume(source: String): String {
        val superAt = source.indexOf("super.onResume()")
        require(superAt >= 0) { "the reading screen has no Activity onResume" }
        val start = source.lastIndexOf("override fun onResume()", superAt)
        require(start >= 0) { "super.onResume() is not inside an onResume override" }
        val end = source.indexOf("\n    }", superAt)
        require(end > superAt) { "the onResume body is not terminated at method indentation" }
        return source.substring(start, end)
    }

    private fun readingScreenSource(): String {
        val file = READING_SCREEN_CANDIDATES.map { File(it) }.firstOrNull { it.isFile }
        requireNotNull(file) {
            "the reading screen source must be readable from the test working " +
                "directory; searched: ${READING_SCREEN_CANDIDATES.joinToString()}"
        }
        return file.readText()
    }

    private companion object {
        /**
         * Every path the screen can legitimately be at, relative to the module
         * directory the test runs from. Listed explicitly so a move is a visible
         * test failure rather than a silent skip.
         */
        val READING_SCREEN_CANDIDATES = listOf(
            "../app/src/main/kotlin/com/arkadia/sonata/MainActivity.kt",
            "app/src/main/kotlin/com/arkadia/sonata/MainActivity.kt",
            "src/main/kotlin/com/arkadia/sonata/MainActivity.kt",
        )
    }
}
