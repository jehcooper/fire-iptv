package app.sideline.tv.ui

import androidx.compose.foundation.focusable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.robolectric.Robolectric
import androidx.compose.ui.semantics.SemanticsActions
import app.sideline.tv.data.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28])
class SearchFocusTest {
    @get:Rule val ui = createEmptyComposeRule()
    @Test fun insertingLibraryPreservesFocusedCard() {
        val session = SearchSession("tulsa")
        val focus = SearchFocus()
        session.update { it.copy(genres=listOf(TmdbApi.Genre("1","Comedy",false))) }
        val host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        host.get().setContent {
            val order = session.results.order
            LazyColumn {
                order.forEach { row ->
                    item(key=row) { Text(row, focus.card(row == order.first()).focusable()) }
                }
            }
        }
        ui.onNodeWithText("tags").performSemanticsAction(SemanticsActions.RequestFocus)
        ui.onNodeWithText("tags").assertIsFocused()
        ui.runOnIdle { session.library(listOf(Movie("a",1,"Tulsa",null,"","mp4",null))) }
        ui.onNodeWithText("tags").assertIsFocused()
        host.close()
    }
}