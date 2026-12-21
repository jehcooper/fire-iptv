package app.sideline.tv.data

import java.io.*
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.CheckedOutputStream

/** Disposable, app-private acceleration file. The provider JSON remains authoritative.
 * Never persist preferences or account credentials here. Reapply edits after loading. */
internal object LiveSnapshot {
    private const val VERSION = 0x45545601
    private const val MAX_ROWS = 100_000
    private fun sidecar(source: File) = File(source.path + ".live-v1")
    private fun checksum(file: File): Long {
        val crc = CRC32()
        val block = ByteArray(65536)
        file.inputStream().use { input ->
            while (true) {
                val n = input.read(block)
                if (n < 0) break
                crc.update(block, 0, n)
            }
        }
        return crc.value
    }

    fun read(source: File, account: String): List<Channel>? {
        val cache = sidecar(source)
        if (!cache.isFile || !source.isFile) return null
        return try {
            val crc = CRC32()
            DataInputStream(CheckedInputStream(cache.inputStream().buffered(65536), crc)).use { input ->
                if (input.readInt() != VERSION || input.readUTF() != account ||
                    input.readLong() != source.length() || input.readLong() != checksum(source)) return null
                val count = input.readInt()
                if (count !in 1..MAX_ROWS) return null
                val rows = ArrayList<Channel>(count)
                repeat(count) {
                    rows.add(Channel(account, input.readInt(), input.readUTF(),
                        input.readUTF().ifEmpty { null }, input.readUTF(), input.readUTF().ifEmpty { null },
                        input.readBoolean(), input.readInt()))
                }
                val actual = crc.value
                if (input.readLong() == actual && input.read() == -1) rows else null
            }
        } catch (_: IOException) { null }
    }

    fun save(source: File, rows: List<Channel>) {
        if (rows.size !in 1..MAX_ROWS || !source.isFile) return
        val cache = sidecar(source)
        val tmp = File(cache.path + ".part")
        try {
            val crc = CRC32()
            DataOutputStream(CheckedOutputStream(tmp.outputStream().buffered(65536), crc)).use { out ->
                out.writeInt(VERSION)
                out.writeUTF(rows.first().accountId)
                out.writeLong(source.length())
                out.writeLong(checksum(source))
                out.writeInt(rows.size)
                for (c in rows) {
                    out.writeInt(c.streamId)
                    out.writeUTF(c.name)
                    out.writeUTF(c.logo.orEmpty())
                    out.writeUTF(c.categoryId)
                    out.writeUTF(c.epgId.orEmpty())
                    out.writeBoolean(c.hasArchive)
                    out.writeInt(c.archiveDays)
                }
                out.writeLong(crc.value)
            }
            tmp.renameTo(cache)
        } catch (_: IOException) {
            // A full disk or oversized field must never block normal catalogue loading.
        } finally { tmp.delete() }
    }
}
