package com.lightticket.sbb.ticket

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PortalInboxTest {
    private fun tmp(): File = Files.createTempDirectory("portal").toFile()

    private fun PortalInbox.download(content: String): File = partFile().apply { writeText(content) }

    @Test
    fun safeNames() {
        assertEquals("passwd.pdf", PortalInbox.safeName("../../etc/passwd"))
        assertEquals("Billett.pdf", PortalInbox.safeName(".pdf"))
        assertEquals("Billett Zürich (2).pdf", PortalInbox.safeName("Billett Zürich (2).PDF"))
        assertEquals("a_b_.pdf", PortalInbox.safeName("a<b>"))
    }

    @Test
    fun acceptsOnlyPdfAndKeepsNamesUnique() {
        val inbox = PortalInbox(tmp())
        assertEquals("Billett.pdf", inbox.accept(inbox.download("%PDF-1.4 a"), "Billett.pdf"))
        assertEquals("Billett (2).pdf", inbox.accept(inbox.download("%PDF-1.4 b"), "Billett.pdf"))
        assertNull(inbox.accept(inbox.download("<html>Login</html>"), "x.pdf"))
        val names = inbox.list().map { it.name }.sorted()
        assertEquals(listOf("Billett (2).pdf", "Billett.pdf"), names)
        assertTrue(inbox.list().all { it.source == Source.PORTAL })
        assertEquals(0, inbox.dir.listFiles()!!.count { it.name.endsWith(".part") })
    }

    @Test
    fun deleteStaysInsideTheInbox() {
        val dir = tmp()
        val outside = File(dir, "geheim.pdf").apply { writeText("%PDF-x") }
        val inbox = PortalInbox(dir)
        inbox.accept(inbox.download("%PDF-1.4"), "a.pdf")
        assertFalse(inbox.delete("../../geheim.pdf"))
        assertTrue(outside.exists())
        assertTrue(inbox.delete("a.pdf"))
        assertEquals(0, inbox.list().size)
    }

    @Test
    fun tokenRoundTrip() {
        val inbox = PortalInbox(tmp())
        assertNull(inbox.token)
        inbox.token = "abc"
        assertEquals("abc", inbox.token)
        inbox.token = null
        assertNull(inbox.token)
    }

    @Test
    fun cleansInterruptedDownloads() {
        val inbox = PortalInbox(tmp())
        inbox.download("%PDF-halb")
        inbox.cleanParts()
        assertEquals(0, inbox.dir.listFiles()!!.size)
    }
}
