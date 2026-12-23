package app.sideline.tv.ui

import androidx.compose.ui.geometry.Rect
import app.sideline.tv.data.TmdbApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class HomeShelfTest {
    @Test fun scrollingCardsKeepSameVerticalTargetEvenDuringZoom() {
        val bounds = HomeShelfBounds()
        val first = Rect(8f, 25f, 223f, 140f)
        assertEquals(first, bounds.calculateRectForParent(first))
        for (height in listOf(198, 175, 140, 297)) {
            bounds.height = height
            for (card in listOf(first, Rect(225f, 20.2f, 450f, 144f), first)) {
                assertEquals(Rect(card.left, 0f, card.right, height.toFloat()), bounds.calculateRectForParent(card))
            }
        }
    }

    @Test fun profileHandlesMissingBiographyAndKeepsAvailableFacts() {
        val partial = Json.parseToJsonElement("""{"biography":"  ","birthday":null,"place_of_birth":"Ottawa"}""").jsonObject
        assertEquals(TmdbApi.Profile(facts = "Ottawa"), TmdbApi.profileFrom(partial))
        val full = Json.parseToJsonElement("""{"biography":" Actor and writer. ","known_for_department":"Acting","profile_path":"/portrait.jpg"}""").jsonObject
        val result = TmdbApi.profileFrom(full)
        assertEquals("Actor and writer.", result.biography)
        assertEquals("Acting", result.facts)
        assertTrue(result.portrait!!.endsWith("/w185/portrait.jpg"))
    }
}
