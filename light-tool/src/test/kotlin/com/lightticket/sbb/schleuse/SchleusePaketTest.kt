package com.lightticket.sbb.schleuse

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class SchleusePaketTest {
    /** The vector the web page's test writes and checks (schleuse/test/paket.test.js). */
    private val vektor: Map<String, String> =
        requireNotNull(javaClass.getResourceAsStream("/schleuse-vektor.txt")) { "schleuse-vektor.txt fehlt" }
            .bufferedReader(Charsets.UTF_8).readLines()
            .filter { !it.startsWith("#") && it.contains('=') }
            .associate { it.substringBefore('=') to it.substringAfter('=') }

    private fun hex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

    @Test
    fun `the code gives the same storage number as in the browser`() {
        assertEquals(vektor.getValue("id"), SchleusePaket.ableiten(vektor.getValue("code")).id)
    }

    @Test
    fun `a parcel sealed in the browser opens here unchanged`() {
        val key = SchleusePaket.ableiten(vektor.getValue("code")).key
        val paket = SchleusePaket.oeffnen(key, hex(vektor.getValue("paket")))
        assertContentEquals(hex(vektor.getValue("pdf")), paket.pdf)
        assertTrue(SchleusePaket.istPdf(paket.pdf))
        assertEquals(
            mapOf(
                "name" to vektor.getValue("name"),
                "von" to vektor.getValue("von"),
                "bis" to vektor.getValue("bis"),
                "strecke" to vektor.getValue("strecke"),
            ),
            paket.kopf,
        )
    }

    @Test
    fun `a wrong code does not open the parcel`() {
        val fremd = SchleusePaket.ableiten("0000000000000000").key
        val e = assertFailsWith<PaketFehler> { SchleusePaket.oeffnen(fremd, hex(vektor.getValue("paket"))) }
        assertEquals("Der Code passt nicht zu diesem Billett.", e.message)
    }

    @Test
    fun `a changed parcel does not open`() {
        val key = SchleusePaket.ableiten(vektor.getValue("code")).key
        val paket = hex(vektor.getValue("paket"))
        paket[paket.size - 1] = (paket[paket.size - 1].toInt() xor 1).toByte()
        assertFailsWith<PaketFehler> { SchleusePaket.oeffnen(key, paket) }
        assertFailsWith<PaketFehler> { SchleusePaket.oeffnen(key, ByteArray(20)) }
    }
}
