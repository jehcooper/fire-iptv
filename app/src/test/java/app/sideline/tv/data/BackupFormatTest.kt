package app.sideline.tv.data

import org.junit.Assert.*
import org.junit.Test

class BackupFormatTest {
    private val profiles: Store = mapOf("current" to "p2", "list" to
        """[{"id":"main","name":"Me"},{"id":"p2","name":"Guest","avatar":"photo"}]""")
    private val data = BackupFormat.names(BackupFormat.people(profiles)).associateWith {
        if (it == "profiles") profiles else mapOf("label" to it, "set" to setOf("a"), "on" to true,
            "time" to 12345678901L, "num" to 3, "speed" to 1.5f)
    }
    private val snapshot = Snapshot(data, mapOf("p2" to byteArrayOf(1,2,3)))

    @Test fun missingPhotoUsesBuiltInIconOnlyInExport() {
        val original = snapshot.copy(photos = emptyMap())
        var restored: Snapshot? = null
        BackupFormat.restore(BackupFormat.export(original)) { restored = it }
        val result = requireNotNull(restored)
        assertEquals("a:1", BackupFormat.people(result.stores.getValue("profiles"))[1].avatar)
        assertEquals("photo", BackupFormat.people(original.stores.getValue("profiles"))[1].avatar)
        assertEquals(data["resume_p_p2"], result.stores["resume_p_p2"])
    }

    @Test fun roundTrip() {
        val result = BackupFormat.decode(BackupFormat.encode(snapshot))
        assertEquals(data, result.stores)
        assertTrue(result.stores.keys.containsAll(listOf("viewing_p_p2","sports27_p_p2","resume_p_p2","sideline_p_p2")))
        assertArrayEquals(snapshot.photos["p2"], result.photos["p2"])
    }

    @Test fun legacyPreservesUnlistedStores() {
        val current = data.toMutableMap()
        BackupFormat.restore("""{"app":"Empire TV","format":1,"prefs":{"sideline":{},"progress":{},"resume":{},"reminders":{}}}""") {
            current.putAll(it.stores)
        }
        assertTrue(current.getValue("resume").isEmpty())
        assertEquals(data["viewing_p_p2"],current["viewing_p_p2"])
        assertEquals(profiles,current["profiles"])
    }

    @Test fun invalidFilesNeverReachWriter() {
        val good = BackupFormat.encode(snapshot)
        val bad = listOf(good.dropLast(1), good.replace("Guest","Other"),
            BackupFormat.encode(snapshot.copy(stores = data + ("companion" to emptyMap<String, Any>()))),
            BackupFormat.encode(snapshot.copy(stores = data + ("profiles" to mapOf("list" to """[{"id":"../","name":"Test"}]""")))),
            """{"app":"Empire TV","format":1,"prefs":{"sideline":{},"progress":{},"resume":{},"reminders":{"x":{"t":"i","v":"bad"}}}}""")
        for (file in bad) assertThrows(IllegalArgumentException::class.java) {
            BackupFormat.restore(file) { fail("Existing setup would change") }
        }
    }
}
