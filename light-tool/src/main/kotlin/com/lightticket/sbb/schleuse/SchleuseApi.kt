package com.lightticket.sbb.schleuse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

class SchleuseFehler(val art: Art, message: String) : Exception(message) {
    enum class Art { NICHT_DA, ZU_GROSS, SERVER }
}

/**
 * Client of the Billett-Schleuse relay (schleuse/ in this repo): fetch the
 * encrypted parcel under its storage number, and tell the relay to delete it
 * once the ticket is safely on the phone. HttpURLConnection only (SDK
 * allowlist), like the timetable client.
 *
 * The pickup code itself is never sent: the number is derived from it
 * ([SchleusePaket.ableiten]) and the parcel is decrypted on the phone.
 */
object SchleuseApi {
    /**
     * Where the page and the relay live (decided 14.12.2026: perron.okura.ch).
     * Not deployed yet: until then every fetch ends in «nicht erreichbar».
     */
    const val SEITE = "perron.okura.ch/s"
    private const val API = "https://$SEITE/api/b/"

    private fun open(id: String, method: String): HttpURLConnection {
        require(id.matches(Regex("[0-9a-f]{32}"))) { "keine Ablage-Nummer" }
        return (URL(API + id).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 30_000
            instanceFollowRedirects = false
            useCaches = false
        }
    }

    /** The encrypted parcel. Throws [SchleuseFehler] (not there, too large, server) or an IOException (no network). */
    suspend fun hole(id: String): ByteArray = withContext(Dispatchers.IO) {
        val conn = open(id, "GET")
        try {
            when (val status = conn.responseCode) {
                200 -> Unit
                404 -> throw SchleuseFehler(SchleuseFehler.Art.NICHT_DA, "Unter diesem Code liegt kein Billett.")
                else -> throw SchleuseFehler(SchleuseFehler.Art.SERVER, "Die Schleuse antwortet mit HTTP $status.")
            }
            conn.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > SchleusePaket.MAX_PAKET) {
                        throw SchleuseFehler(SchleuseFehler.Art.ZU_GROSS, "Das Paket ist zu gross für ein Billett.")
                    }
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    /** Deletes the parcel on the relay. Best effort: it expires after 48 hours anyway. */
    suspend fun bestaetige(id: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val conn = open(id, "DELETE")
            try { conn.responseCode in 200..299 } finally { conn.disconnect() }
        } catch (_: Exception) {
            false
        }
    }
}
