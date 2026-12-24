package app.sideline.tv.ui

import org.junit.Test
import org.junit.Assert.*

class MoviePresentationTest {
    @Test fun noLegacyLibraryOverlay() {
        val ui = java.io.File("src/main/java/app/sideline/tv/ui")
        assertTrue(ui.isDirectory)
        val old = Regex("[✓✔]\\s*in library", RegexOption.IGNORE_CASE)
        ui.walkTopDown().filter { it.extension == "kt" }.forEach {
            assertFalse(it.name, old.containsMatchIn(it.readText()))
        }
    }

    @Test fun ratingsRespectAvailabilityAndMissingScores() {
        assertEquals("▶  ★ 8.1",profileRating(posterScore(8.12,"7.0"),true))
        assertEquals("▶  ★ 7.0",profileRating(posterScore(null,"7"),true))
        assertEquals("★ 7.0",profileRating(posterScore(7.0,null),false))
        assertEquals("▶  ★ —",profileRating(posterScore(0.0,"N/A"),true))
    }

    @Test fun inlinePlotKeepsAllWords() {
        val plot = "A long synopsis with punctuation and paragraphs.\n".repeat(45)
        assertEquals(plot,synopsisParts(plot).joinToString(""))
        assertEquals(listOf("Short plot"),synopsisParts("Short plot"))
    }
}