package app.sideline.tv.ui

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.robolectric.Robolectric
import androidx.compose.ui.input.key.Key
import app.sideline.tv.SidelineApp
import app.sideline.tv.data.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalTestApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], qualifiers = "w960dp-h540dp-land-mdpi", application = SidelineApp::class)
class VodTraversalTest {
    @get:Rule val ui = createEmptyComposeRule()
    @Test fun movies() = traverse(false)
    @Test fun series() = traverse(true)

    private fun traverse(series: Boolean) {
        val repo = SidelineApp.repo
        val cats = listOf(Category("a","1","Drama"))
        repo.vodCategories.value = cats
        repo.seriesCategories.value = cats
        repo.movies.value = listOf(Movie("a",1,"Film",null,"1","mp4",null))
        repo.series.value = listOf(Series("a",1,"Show",null,"1",null,null))
        SidelineApp.prefs.setWatchlist(listOf("vod:a:1","series:a:1"))
        val kind = if (series) "episode" else "movie"
        SidelineApp.progress.update(ProgressEntry("test",kind,"a","Resume",position=120000,
            duration=3600000,updated=System.currentTimeMillis(),streamId=1,seriesId=1))
        val entry = TabEntry().apply { pending = if (series) Tab.Series else Tab.Movies }
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        host.get().setContent {
            CompositionLocalProvider(LocalEntry provides entry) {
                SidelineTheme { if (series) SeriesScreen() else MoviesScreen() }
            }
        }
        val labels = listOfNotNull(if (Tmdb.configured) "Featured" else null,
            "Continue watching","Watchlist","All titles","Recently added","Drama")
        fun move(key: Key, label: String) {
            ui.onRoot().performKeyInput { pressKey(key) }
            ui.waitForIdle()
            val text = hasText(label, substring=true)
            ui.onNode(isFocused() and (text or hasAnyDescendant(text)), useUnmergedTree=true).assertExists()
        }
        ui.waitForIdle()
        for (i in labels.indexOf("Watchlist")-1 downTo 0) move(Key.DirectionUp, labels[i])
        repeat(10) {
            labels.drop(1).forEach { move(Key.DirectionDown,it) }
            labels.dropLast(1).asReversed().forEach { move(Key.DirectionUp,it) }
        }
        host.close()
    }
}
