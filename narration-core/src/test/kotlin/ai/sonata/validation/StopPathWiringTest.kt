package ai.sonata.validation

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/**
 * Stopping a read must be one operation, whichever control the user pressed.
 *
 * The notification's Stop action arrives as an intent; the bound screens call
 * [stop]. They are the same user request, but they were not the same code:
 *
 * ```kotlin
 * // the intent path, before this change
 * SpeechCommand.Stop -> { inFlight = InFlightUtterance.NONE; stopSelf() }
 * // the bound path
 * fun stop() { inFlight = NONE; tts.stop(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
 * ```
 *
 * The intent path never stopped the engine and never removed the foreground
 * notification; it relied on `onDestroy` running asynchronously. Until it did,
 * `isPlaying` was still true, so a bound screen kept painting "Playing" after the
 * user had pressed Stop — a state line that contradicts the control that was just
 * used.
 *
 * Lives in narration-core for the same reason as its siblings: the app module's JVM
 * job excludes any source that names an Android-bound class, so a guard that names
 * the service cannot run there.
 */
class StopPathWiringTest {

    @Test
    fun `the notification stop action and the bound stop are one operation`() {
        assertEquals(emptyList<String>(), serviceDefects(serviceSource()))
    }

    @Test
    fun `the guard detects the pre-repair stop paths`() {
        // Negative control on the real file: restore both call sites to the shapes
        // this change removed. The one implementation is left in place, so only the
        // routing defects are reported — which is exactly the pre-repair service.
        val repaired = serviceSource()
        val stripped = repaired
            .replace(
                "SpeechCommand.Stop   -> stopReading()",
                "SpeechCommand.Stop   -> { inFlight = InFlightUtterance.NONE; stopSelf() }",
            )
            .replace(
                "fun stop()   = stopReading()",
                "fun stop()   { inFlight = InFlightUtterance.NONE; tts.stop(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }",
            )

        require(stripped != repaired) {
            "the negative control did not match the service source; the guard would " +
                "silently stop discriminating"
        }

        assertEquals(
            listOf(
                "the notification stop action does not route through the one stop implementation",
                "the bound stop does not route through the one stop implementation",
                "the notification stop action still stops the service without stopping the read",
            ),
            serviceDefects(stripped),
        )
    }

    @Test
    fun `the guard detects a stop implementation that leaves the read playing`() {
        // Second negative control, on the body rather than the call sites: the one
        // implementation must actually stop the engine. Without this, a future edit
        // could route both controls to a helper that only calls `stopSelf()`.
        val repaired = serviceSource()
        val stripped = repaired.replace("        tts.stop()\n", "")

        require(stripped != repaired) {
            "the negative control did not match the service source; the guard would " +
                "silently stop discriminating"
        }

        assertEquals(
            listOf("the stop path does not stop the engine"),
            serviceDefects(stripped),
        )
    }

    // ── the predicate ─────────────────────────────────────────────────────────

    private fun serviceDefects(source: String): List<String> = buildList {
        val body = methodBody(source, STOP_SIGNATURE)
        if (body == null) {
            add("there is no single stop implementation")
            return@buildList
        }
        if (!body.contains("tts.stop()")) {
            add("the stop path does not stop the engine")
        }
        if (!body.contains("stopForeground(STOP_FOREGROUND_REMOVE)")) {
            add("the stop path does not remove the foreground notification")
        }
        if (!body.contains("stopSelf()")) {
            add("the stop path does not stop the service")
        }
        if (!body.contains("inFlight = InFlightUtterance.NONE")) {
            add("the stop path leaves an utterance in flight")
        }

        if (!source.contains("SpeechCommand.Stop   -> stopReading()")) {
            add("the notification stop action does not route through the one stop implementation")
        }
        if (!source.contains("fun stop()   = stopReading()")) {
            add("the bound stop does not route through the one stop implementation")
        }
        if (source.contains("SpeechCommand.Stop   -> { inFlight = InFlightUtterance.NONE; stopSelf() }")) {
            add("the notification stop action still stops the service without stopping the read")
        }
    }

    /** The text between a method's braces, or null when the method is absent. */
    private fun methodBody(source: String, signature: String): String? {
        val start = source.indexOf(signature)
        if (start < 0) return null
        val open = source.indexOf('{', start + signature.length)
        if (open < 0) return null
        var depth = 0
        for (i in open until source.length) {
            when (source[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return source.substring(open + 1, i)
                }
            }
        }
        return null
    }

    private fun serviceSource(): String {
        val file = SERVICE_CANDIDATES.map { File(it) }.firstOrNull { it.isFile }
        requireNotNull(file) {
            "the speech service source must be readable from the test working directory; " +
                "searched: ${SERVICE_CANDIDATES.joinToString()}"
        }
        return file.readText()
    }

    private companion object {
        const val STOP_SIGNATURE = "private fun stopReading()"

        /** Every path the source can legitimately be at, relative to this module. */
        val SERVICE_CANDIDATES = listOf(
            "../app/src/main/kotlin/com/arkadia/sonata/SpeechService.kt",
            "app/src/main/kotlin/com/arkadia/sonata/SpeechService.kt",
            "src/main/kotlin/com/arkadia/sonata/SpeechService.kt",
        )
    }
}
