package com.lightticket.sbb.schleuse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AbholcodeTest {
    @Test
    fun `dashes, spaces and case do not matter`() {
        assertEquals("K7QM2R9DXA4THP3W", Abholcode.lese("k7qm-2r9d xa4t_hp3w"))
        assertEquals("K7QM2R9DXA4THP3W", Abholcode.lese(" K7QM 2R9D XA4T HP3W "))
    }

    @Test
    fun `O counts as zero, I and L as one`() {
        assertEquals("0000111111110110", Abholcode.lese("OOOO-IIII-LLLL-oilO"))
    }

    @Test
    fun `from a scanned pickup slip only the part after the hash counts`() {
        assertEquals("K7QM2R9DXA4THP3W", Abholcode.lese("https://perron.okura.ch/s/#K7QM2R9DXA4THP3W"))
    }

    @Test
    fun `too short, too long or foreign characters give null`() {
        assertNull(Abholcode.lese("K7QM-2R9D-XA4T"))
        assertNull(Abholcode.lese("K7QM-2R9D-XA4T-HP3W-A"))
        assertNull(Abholcode.lese("K7QM-2R9D-XA4T-HP3U")) // there is no U
        assertNull(Abholcode.lese("K7QM-2R9D-XA4T-HP3WU")) // a wrong character is not dropped silently
        assertNull(Abholcode.lese(""))
        assertNull(Abholcode.lese("https://example.org/irgendwas"))
    }

    @Test
    fun `shown in groups of four`() {
        assertEquals("K7QM-2R9D-XA4T-HP3W", Abholcode.zeige("K7QM2R9DXA4THP3W"))
        assertEquals("K7QM2R9DXA4THP3W", Abholcode.lese(Abholcode.zeige("K7QM2R9DXA4THP3W")))
    }

    @Test
    fun `while typing only valid characters stay, grouped, at most sixteen`() {
        assertEquals("", Abholcode.beimTippen(""))
        assertEquals("K7Q", Abholcode.beimTippen("k7q"))
        assertEquals("K7QM-2", Abholcode.beimTippen("k7qm2"))
        assertEquals("K7QM-2R9D", Abholcode.beimTippen("K7QM-2R9D-"))
        assertEquals("0011", Abholcode.beimTippen("o?OiL u"))
        assertEquals("K7QM-2R9D-XA4T-HP3W", Abholcode.beimTippen("K7QM2R9DXA4THP3WZZZ"))
    }
}
