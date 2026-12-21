package app.sideline.tv.data

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class LiveSnapshotTest {
    @Test fun roundTripAndInvalidate() {
        val source = File.createTempFile("catalogue", ".json")
        val snapshot = File(source.path + ".live-v1")
        try {
            val list = List(9814) { i ->
                Channel("live", i, "CA | Montréal 🎬 $i HD", if (i%2 == 0) null else "icon-$i",
                    (i%100).toString(), if (i%3 == 0) null else "epg.$i", i%2 == 0, i%8)
            }
            source.writeText("[1]")
            assertNull(LiveSnapshot.read(source, "live"))
            LiveSnapshot.save(source, list)
            assertEquals(list, LiveSnapshot.read(source, "live"))
            assertNull(LiveSnapshot.read(source, "other"))
            source.writeText("[2]")
            assertNull(LiveSnapshot.read(source, "live"))
            source.writeText("[1]")
            val data = snapshot.readBytes()
            data[data.size-1] = (data.last().toInt() xor 1).toByte()
            snapshot.writeBytes(data)
            assertNull(LiveSnapshot.read(source, "live"))
            snapshot.writeBytes(data.copyOf(200))
            assertNull(LiveSnapshot.read(source, "live"))
            LiveSnapshot.save(source, list.take(3))
            assertEquals(list.take(3), LiveSnapshot.read(source, "live"))
            source.delete()
            assertNull(LiveSnapshot.read(source, "live"))
        } finally {
            source.delete()
            snapshot.delete()
        }
    }
}
