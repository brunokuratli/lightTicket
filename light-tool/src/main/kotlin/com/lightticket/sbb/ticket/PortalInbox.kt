package com.lightticket.sbb.ticket

import java.io.File

/**
 * Tickets fetched from the portal, kept in the tool's private storage
 * (filesDir/portal/billette), plus the portal device token
 * (filesDir/portal/token). Plain java.io, so it is unit-tested on the JVM.
 *
 * Fetch order is «download to .part → check %PDF → rename → delete in the
 * portal», so a ticket is only removed from the portal once it is safely here.
 */
class PortalInbox(filesDir: File) {

    private val root = File(filesDir, "portal")
    val dir = File(root, "billette")
    private val tokenFile = File(root, "token")

    var token: String?
        get() = tokenFile.takeIf { it.exists() }?.readText()?.trim()?.ifBlank { null }
        set(value) {
            root.mkdirs()
            if (value == null) tokenFile.delete() else tokenFile.writeText(value)
        }

    /** Ticket files, newest first, in the same shape as the Tool Manager list. */
    fun list(): List<SharedTicket> =
        SharedTickets.from(
            (dir.listFiles() ?: emptyArray()).map { Triple(it.name, it.isFile, it.lastModified()) },
        ).filter { it.kind == FileKind.PDF }.map { it.copy(source = Source.PORTAL) }

    fun file(name: String): File? =
        File(dir, safeName(name)).takeIf { it.isFile && it.parentFile == dir }

    fun delete(name: String): Boolean = file(name)?.delete() ?: false

    /** A fresh temporary file for one download. */
    fun partFile(): File {
        dir.mkdirs()
        return File.createTempFile(".dl", ".part", dir)
    }

    /**
     * Moves a finished download into the inbox. Returns the stored name, or
     * null (and deletes the part) if it is not a PDF.
     */
    fun accept(part: File, wantedName: String): String? {
        if (!isPdf(part)) { part.delete(); return null }
        val name = uniqueName(safeName(wantedName))
        val target = File(dir, name)
        if (!part.renameTo(target)) { part.copyTo(target, overwrite = false); part.delete() }
        return name
    }

    /** Leftovers of interrupted downloads. */
    fun cleanParts() {
        dir.listFiles()?.filter { it.name.startsWith(".dl") && it.name.endsWith(".part") }?.forEach { it.delete() }
    }

    private fun uniqueName(name: String): String {
        if (!File(dir, name).exists()) return name
        val base = name.removeSuffix(".pdf")
        var n = 2
        while (File(dir, "$base ($n).pdf").exists()) n++
        return "$base ($n).pdf"
    }

    companion object {
        /** No path parts, no hidden files, always «.pdf». */
        fun safeName(name: String): String {
            val base = name.substringAfterLast('/').substringAfterLast('\\')
                .removeSuffix(".pdf").removeSuffix(".PDF")
                .replace(Regex("""[^\p{L}\p{N} ._()-]+"""), "_")
                .trimStart('.', ' ', '_')
                .trim()
                .take(80)
            return (base.ifBlank { "Billett" }) + ".pdf"
        }

        fun isPdf(f: File): Boolean = try {
            f.inputStream().use { s ->
                val head = ByteArray(5)
                s.read(head) == 5 && String(head, Charsets.US_ASCII) == "%PDF-"
            }
        } catch (_: Exception) {
            false
        }
    }
}
