package com.lightticket.sbb.schleuse

import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/** What the pickup code turns into: the storage number on the server and the key. */
class Schluessel(val id: String, val key: ByteArray)

/** An opened parcel: the header fields and the original ticket PDF. */
class Paket(val kopf: Map<String, String>, val pdf: ByteArray)

class PaketFehler(message: String) : Exception(message)

/**
 * The encrypted parcel of the Billett-Schleuse, counterpart of
 * schleuse/public/s/lib/paket.js (the test vector in
 * src/test/resources/schleuse-vektor.txt keeps both in step).
 *
 * PBKDF2 (SHA-256, 100 000 rounds) turns the code into 48 bytes: 16 for the
 * storage number, 32 for the AES-256 key. The server only ever sees the
 * number and ciphertext.
 *
 * Plain text: «perron-billett 1\n», lines «name=value\n», empty line, PDF bytes.
 * Parcel:     12 bytes IV, then AES-GCM (additional data = SALZ) with a 16-byte tag.
 *
 * javax.crypto only, so it runs in unit tests on the JVM.
 */
object SchleusePaket {
    const val SALZ = "perron-schleuse-v1"
    const val RUNDEN = 100_000
    const val KOPFZEILE = "perron-billett 1"
    const val MAX_PDF = 5 * 1024 * 1024
    /** Upper bound of a parcel on the server: PDF, header, IV and tag. */
    const val MAX_PAKET = MAX_PDF + 8 * 1024
    val FELDER = setOf("name", "von", "bis", "strecke")

    private const val IV_BYTES = 12
    private const val KOPF_SUCHE = 4096

    fun ableiten(code: String): Schluessel {
        val spec = PBEKeySpec(code.toCharArray(), SALZ.toByteArray(Charsets.US_ASCII), RUNDEN, 48 * 8)
        val bytes = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        val id = bytes.copyOfRange(0, 16).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        return Schluessel(id, bytes.copyOfRange(16, 48))
    }

    /** Decrypts and splits a parcel. A wrong code or a changed parcel fails here. */
    fun oeffnen(key: ByteArray, paket: ByteArray): Paket {
        if (paket.size <= IV_BYTES + 16) throw PaketFehler("Das ist kein Paket der Schleuse.")
        val klar = try {
            Cipher.getInstance("AES/GCM/NoPadding").run {
                init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, paket, 0, IV_BYTES))
                updateAAD(SALZ.toByteArray(Charsets.US_ASCII))
                doFinal(paket, IV_BYTES, paket.size - IV_BYTES)
            }
        } catch (_: java.security.GeneralSecurityException) {
            throw PaketFehler("Der Code passt nicht zu diesem Billett.")
        }
        var ende = -1
        for (i in 0 until minOf(klar.size - 1, KOPF_SUCHE)) {
            if (klar[i] == '\n'.code.toByte() && klar[i + 1] == '\n'.code.toByte()) { ende = i; break }
        }
        if (ende < 0) throw PaketFehler("Das Paket hat keinen Kopf.")
        val zeilen = String(klar, 0, ende, Charsets.UTF_8).split('\n')
        if (zeilen.first() != KOPFZEILE) throw PaketFehler("Das Paket hat keinen Kopf.")
        val kopf = zeilen.drop(1).mapNotNull { z ->
            val i = z.indexOf('=')
            if (i > 0 && z.substring(0, i) in FELDER) z.substring(0, i) to z.substring(i + 1) else null
        }.toMap()
        return Paket(kopf, klar.copyOfRange(ende + 2, klar.size))
    }

    fun istPdf(bytes: ByteArray): Boolean =
        bytes.size > 5 && String(bytes, 0, 5, Charsets.US_ASCII) == "%PDF-"
}
