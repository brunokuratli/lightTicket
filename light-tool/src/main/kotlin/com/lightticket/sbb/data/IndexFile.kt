package com.lightticket.sbb.data

import java.io.File

/**
 * A small text file that survives a crash while writing. New content goes to a
 * temporary file first and then takes the place of the old one, which is kept as
 * a backup. No Android and no JSON in here, so it is tested on the JVM.
 */
class IndexFile(private val file: File) {

    private val backup = File(file.path + ".bak")
    private val fresh = File(file.path + ".neu")

    /** True as long as nothing was ever written: an empty wallet, not a damaged one. */
    val isNew: Boolean get() = !file.exists() && !backup.exists()

    /**
     * The content as [parse] reads it, from the backup if the file itself is
     * damaged or missing. Null if neither can be read.
     */
    fun <T : Any> read(parse: (String) -> T): T? =
        listOf(file, backup).firstNotNullOfOrNull { f ->
            runCatching { parse(f.readText()) }.getOrNull()
        }

    /** Throws if the content could not be stored; the old content is then still there. */
    fun write(text: String) {
        try {
            fresh.outputStream().use { out ->
                out.write(text.toByteArray())
                out.fd.sync() // on the disk before it replaces the old file
            }
        } catch (e: Exception) {
            fresh.delete()
            throw e
        }
        if (file.exists()) check(file.renameTo(backup)) { "Sicherung des Verzeichnisses fehlgeschlagen" }
        check(fresh.renameTo(file)) { "Verzeichnis nicht geschrieben" }
    }
}
