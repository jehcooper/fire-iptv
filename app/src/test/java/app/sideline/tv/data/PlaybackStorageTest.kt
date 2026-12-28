package app.sideline.tv.data

import android.content.Context
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[28], application=android.app.Application::class)
class PlaybackStorageTest {
    @Test fun pendingSurvivesRestartAndOldResponseCannotEraseNewPause() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("offline",Context.MODE_PRIVATE)
        val event = PlaybackEvent("m","m","Title",2023,null,null,.3f,false,100)
        PlaybackOutbox(prefs).enqueue(event)
        val queue = PlaybackOutbox(prefs)
        assertEquals(listOf(event),queue.snapshot())
        val next = event.copy(at=200,fraction=.6f)
        queue.enqueue(next)
        queue.acknowledge(event)
        assertEquals(listOf(next),PlaybackOutbox(prefs).snapshot())
        queue.acknowledge(next)
        assertTrue(PlaybackOutbox(prefs).snapshot().isEmpty())
    }

    @Test fun rowAndResumeButtonStayTogether() {
        val context = RuntimeEnvironment.getApplication()
        val progress = WatchProgress(context)
        val resume = context.getSharedPreferences(Profiles.store("resume"),Context.MODE_PRIVATE)
        val item = ProgressEntry("movie:a:1","movie","a","Film",position=420000,duration=7000000,updated=100)
        progress.reconcile(listOf(item),emptyMap(),emptySet())
        assertEquals(item,progress.entries.value.single())
        assertEquals(item.position,resume.getLong(item.key,0))
        progress.reconcile(emptyList(),mapOf(item.key to 200L),emptySet())
        assertTrue(progress.entries.value.isEmpty())
        assertEquals(0L,resume.getLong(item.key,0))
        assertTrue(item.key in progress.done.value)
        progress.reconcile(listOf(item.copy(updated=300)),emptyMap(),emptySet())
        assertFalse(item.key in progress.done.value)
        assertEquals(item.position,resume.getLong(item.key,0))
    }
}