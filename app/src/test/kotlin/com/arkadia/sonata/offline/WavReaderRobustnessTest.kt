package com.arkadia.sonata.offline

import com.arkadia.sonata.export.WavReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The chunk walk in [WavReader] against a file this code did not write.
 *
 * [WavReader] states its contract in its own header: it "returns null for
 * anything it cannot parse rather than throwing: a truncated or foreign file is a
 * real state, and the caller reports it as a failure instead of crashing on it."
 *
 * The platform `TextToSpeech` engine is the producer of exactly such a file, and
 * the caller ([com.arkadia.sonata.engine.PlatformSpeechModel]) relies on that
 * contract: a refusal it can report, not an exception that reaches the UI. A
 * corrupt chunk header is the one input that breaks the walk, because the chunk
 * size is read straight out of the file and used as an offset.
 */
class WavReaderRobustnessTest {

    // ── The defect ────────────────────────────────────────────────────────────

    @Test
    fun `a chunk size that overflows the file returns null instead of throwing`() {
        // 0x7FFFFFF0 is a legal little-endian int and a size no file can hold.
        // Added to the body offset it wraps past Int.MAX_VALUE, so the walk
        // resumes at a negative offset. Reading a chunk id there must not throw.
        val wav = riff(
            chunk("junk", ByteArray(0), declaredSize = 0x7FFFFFF0),
        )

        assertNull(WavReader.parse(wav))
    }

    @Test
    fun `a chunk size that overflows before the data chunk still yields no audio`() {
        // The overflow is followed by a well-formed fmt/data pair. A parser that
        // survives the header must not resynchronise onto it by accident: the
        // walk has no way to know where the corrupt chunk ended.
        val wav = riff(
            chunk("junk", ByteArray(0), declaredSize = 0x7FFFFFF0),
            chunk("fmt ", fmtBody()),
            chunk("data", pcm(4)),
        )

        assertNull(WavReader.parse(wav))
    }

    // ── Positive controls ─────────────────────────────────────────────────────

    @Test
    fun `a foreign LIST chunk before fmt and data is skipped, not read as audio`() {
        val payload = pcm(8)
        val wav = riff(
            chunk("LIST", "INFOISFT".toByteArray(Charsets.US_ASCII)),
            chunk("fmt ", fmtBody()),
            chunk("data", payload),
        )

        val parsed = WavReader.parse(wav)

        assertNotNull(parsed)
        assertEquals(22050, parsed!!.sampleRate)
        assertEquals(1, parsed.channels)
        assertEquals(16, parsed.bitsPerSample)
        assertEquals(payload.size, parsed.pcm.size)
    }

    @Test
    fun `a data chunk shorter than declared keeps the bytes that are there`() {
        val payload = pcm(6)
        val wav = riff(
            chunk("fmt ", fmtBody()),
            chunk("data", payload, declaredSize = 4096),
        )

        val parsed = WavReader.parse(wav)

        assertNotNull(parsed)
        assertEquals(payload.size, parsed!!.pcm.size)
    }

    // ── Builders ──────────────────────────────────────────────────────────────

    private fun riff(vararg chunks: ByteArray): ByteArray {
        val body = chunks.reduceOrNull { acc, c -> acc + c } ?: ByteArray(0)
        return "RIFF".toByteArray(Charsets.US_ASCII) +
            intLe(4 + body.size) +
            "WAVE".toByteArray(Charsets.US_ASCII) +
            body
    }

    /** One chunk: id, declared size, body, and the pad byte an odd size needs. */
    private fun chunk(id: String, body: ByteArray, declaredSize: Int = body.size): ByteArray {
        val pad = if (body.size and 1 == 1) ByteArray(1) else ByteArray(0)
        return id.toByteArray(Charsets.US_ASCII) + intLe(declaredSize) + body + pad
    }

    /** A 16-byte PCM `fmt ` body: mono, 22050 Hz, 16-bit. */
    private fun fmtBody(): ByteArray =
        shortLe(1) + shortLe(1) + intLe(22050) + intLe(44100) + shortLe(2) + shortLe(16)

    private fun pcm(n: Int): ByteArray = ByteArray(n) { (it * 7).toByte() }

    private fun intLe(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v shr 8) and 0xFF).toByte(),
        ((v shr 16) and 0xFF).toByte(),
        ((v shr 24) and 0xFF).toByte(),
    )

    private fun shortLe(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v shr 8) and 0xFF).toByte(),
    )
}
