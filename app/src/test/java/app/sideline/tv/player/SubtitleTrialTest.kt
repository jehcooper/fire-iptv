package app.sideline.tv.player

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.exoplayer.text.SubtitleDecoderFactory
import app.sideline.tv.data.Prefs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class SubtitleTrialTest {
    @Test fun preferencesSurviveReopening() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = Prefs(context)
        for (size in listOf("Small", "Medium", "Large", "Extra large")) {
            prefs.setSubsSize(size)
            assertEquals(size, Prefs(context).subsSize.value)
        }
    }

    @Test fun decodedCueTimes() {
        // Relative in-stream sample vs a whole external file with absolute timestamps.
        for (external in listOf(false, true)) {
            val format = Format.Builder().setSampleMimeType(if (external) MimeTypes.APPLICATION_SUBRIP else MimeTypes.TEXT_VTT).build()
            val decoder = SubtitleDecoderFactory.DEFAULT.createDecoder(format)
            try {
                val input = checkNotNull(decoder.dequeueInputBuffer())
                val bytes = (if (external) "1\n00:00:10,000 --> 00:00:12,000\nTest\n\n"
                    else "WEBVTT\n\n00:00:00.000 --> 00:00:02.000\nTest\n\n").toByteArray()
                input.ensureSpaceForWrite(bytes.size)
                input.data!!.put(bytes)
                input.timeUs = if (external) 0L else 10_000_000L
                input.subsampleOffsetUs = input.timeUs
                input.addFlag(C.BUFFER_FLAG_KEY_FRAME)
                input.flip()
                decoder.queueInputBuffer(input)
                var output = decoder.dequeueOutputBuffer()
                val limit = System.nanoTime() + 3_000_000_000L
                while (output == null && System.nanoTime() < limit) {
                    Thread.sleep(5)
                    output = decoder.dequeueOutputBuffer()
                }
                val sample = checkNotNull(output)
                for (offset in listOf(-2000, 2000)) {
                    val start = 10_000_000L + offset * 1000L
                    val positions = listOf(start - 1, start, start, start + 1_000_000, start + 2_000_000, 0L, start)
                    assertEquals(listOf(false, true, true, true, false, false, true),
                        positions.map { sample.getCues(subtitlePosition(it, offset)).isNotEmpty() })
                }
                sample.release()
            } finally { decoder.release() }
        }
    }
}
