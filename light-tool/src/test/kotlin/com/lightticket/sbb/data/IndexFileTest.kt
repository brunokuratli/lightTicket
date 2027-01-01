package com.lightticket.sbb.data

import java.io.File
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The list of tickets must survive a crash in the middle of writing it. */
class IndexFileTest {
    private val dir: File = Files.createTempDirectory("index").toFile()
    private val file = File(dir, "index.json")
    private val index = IndexFile(file)

    /** Stands in for JSON: a complete text ends with «]». */
    private fun parse(text: String): String {
        require(text.endsWith("]")) { "abgeschnitten" }
        return text
    }

    @AfterTest
    fun cleanUp() {
        dir.deleteRecursively()
    }

    @Test
    fun readsBackWhatWasWritten() {
        assertTrue(index.isNew)
        index.write("[a]")
        index.write("[a,b]")
        assertEquals("[a,b]", index.read(::parse))
        assertFalse(index.isNew)
    }

    @Test
    fun aCutOffFileFallsBackToTheBackup() {
        index.write("[a]")
        index.write("[a,b]")
        file.writeText("[a,")
        assertEquals("[a]", index.read(::parse))
    }

    @Test
    fun aCrashBetweenTheTwoRenamesLosesNothing() {
        index.write("[a]")
        index.write("[a,b]")
        file.delete()
        assertFalse(index.isNew)
        assertEquals("[a]", index.read(::parse))
    }

    @Test
    fun unreadableIsNotTheSameAsEmpty() {
        file.writeText("")
        assertFalse(index.isNew)
        assertNull(index.read(::parse))
    }

    @Test
    fun onlyTheBackupIsBroughtUpToDate() {
        index.write("[a]")
        index.write("[a,b]")
        assertEquals("[a,b]", index.read(::parse) { "$it+" })
        file.writeText("[a,")
        assertEquals("[a]+", index.read(::parse) { "$it+" })
    }

    @Test
    fun aDamagedFileNeverReplacesTheGoodBackup() {
        index.write("[a]")
        index.write("[a,b]")
        file.writeText("[a,")
        index.read(::parse)
        index.write("[a,c]")
        file.writeText("") // damaged again before another change
        assertEquals("[a]", index.read(::parse))
    }
}
