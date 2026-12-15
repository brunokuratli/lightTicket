package com.lightticket.sbb.billett

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WegweiserTest {
    private val texte = Wegweiser.lagen.flatMap { listOf(it.titel, it.hinweis) + it.schritte } + Wegweiser.STAND

    @Test
    fun `every situation has a title and steps`() {
        assertTrue(Wegweiser.lagen.size >= 3)
        assertTrue(Wegweiser.lagen.all { it.titel.isNotBlank() && it.schritte.isNotEmpty() })
    }

    @Test
    fun `swiss spelling and the right address`() {
        assertFalse(texte.any { 'ß' in it })
        assertTrue(texte.any { "perron.okura.ch/s" in it })
    }
}
