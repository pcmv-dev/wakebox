package com.wakebox.app.data

import java.io.File
import java.io.FileOutputStream

/**
 * A text file with a second copy beside it. If the main file is missing or does not decode, it is
 * set aside as `<name>.corrupt` and the copy is restored, so a later save cannot destroy the data.
 */
class RecoverableFile(private val file: File) {

    private val backup = File(file.parentFile, "${file.name}.bak")
    private val corrupt = File(file.parentFile, "${file.name}.corrupt")

    /** Returns null if neither copy can be decoded. [decode] must throw on damaged content. */
    fun <T> read(decode: (String) -> T): T? {
        if (file.exists()) {
            runCatching {
                val text = file.readText(Charsets.UTF_8)
                val value = decode(text)
                // Files saved by older versions have no copy yet.
                if (!backup.exists()) runCatching { replace(backup, text) }
                return value
            }
            runCatching { file.renameTo(corrupt) }
        }
        if (!backup.exists()) return null
        return runCatching {
            val text = backup.readText(Charsets.UTF_8)
            val value = decode(text)
            runCatching { replace(file, text) }
            value
        }.getOrNull()
    }

    fun write(content: String) {
        replace(file, content)
        runCatching { replace(backup, content) }
    }

    private fun replace(target: File, content: String) {
        val tmp = File(target.parentFile, "${target.name}.tmp")
        FileOutputStream(tmp).use { out ->
            out.write(content.toByteArray(Charsets.UTF_8))
            // Reach the disk before the rename, or power loss can leave an empty file.
            out.fd.sync()
        }
        if (!tmp.renameTo(target)) {
            target.writeText(content, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
