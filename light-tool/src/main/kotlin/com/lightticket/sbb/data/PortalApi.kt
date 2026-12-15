package com.lightticket.sbb.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** One ticket waiting in the portal. */
data class PortalTicket(val id: String, val name: String, val size: Long)

class PortalException(message: String, val status: Int = 0) : Exception(message)

/**
 * Client for the ticket portal (portal/ in this repo): sign in with the portal
 * login, list waiting ticket PDFs, download, delete. HttpURLConnection +
 * org.json only (SDK allowlist), like [TransportApi].
 *
 * The device never stores the password, only the device token the portal
 * returns. Tokens can be revoked in the portal under «Angemeldete Geräte».
 */
object PortalApi {

    /**
     * Address of the Perron portal (decided 14.12.2026: no own domain, a
     * subdomain of okura.ch). Not deployed yet: until DNS and the Cloudflare
     * worker exist, sign-in fails with «nicht erreichbar»; see portal/README.md.
     */
    const val BASE_URL = "https://perron.okura.ch"

    private const val MAX_PDF_BYTES = 5L * 1024 * 1024

    private fun open(path: String, method: String, token: String?): HttpURLConnection =
        (URL(BASE_URL + path).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 10_000
            readTimeout = 20_000
            instanceFollowRedirects = false
            token?.let { setRequestProperty("Authorization", "Bearer $it") }
        }

    private fun HttpURLConnection.errorText(): String {
        val body = try { errorStream?.bufferedReader()?.use { it.readText() } } catch (_: Exception) { null }
        val msg = try { body?.let { JSONObject(it).optString("fehler") } } catch (_: Exception) { null }
        return msg?.takeIf { it.isNotBlank() } ?: "Portal antwortet mit HTTP $responseCode."
    }

    private fun HttpURLConnection.json(): JSONObject {
        if (responseCode !in 200..299) throw PortalException(errorText(), responseCode)
        return JSONObject(inputStream.bufferedReader().use { it.readText() })
    }

    /** Portal login → device token. */
    suspend fun login(email: String, password: String, device: String = "Light Phone"): String =
        withContext(Dispatchers.IO) {
            val conn = open("/api/device/login", "POST", null)
            try {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                val body = JSONObject().put("email", email.trim()).put("password", password).put("device", device)
                conn.outputStream.use { it.write(body.toString().toByteArray()) }
                conn.json().getString("token")
            } finally {
                conn.disconnect()
            }
        }

    suspend fun list(token: String): List<PortalTicket> = withContext(Dispatchers.IO) {
        val conn = open("/api/tickets", "GET", token)
        try {
            val arr = conn.json().optJSONArray("billette") ?: return@withContext emptyList()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                PortalTicket(o.optString("id"), o.optString("name"), o.optLong("groesse"))
            }.filter { it.id.matches(Regex("[a-z0-9]{12}")) }
        } finally {
            conn.disconnect()
        }
    }

    /** Downloads one ticket PDF into [target]. */
    suspend fun download(token: String, id: String, target: File) = withContext(Dispatchers.IO) {
        val conn = open("/api/tickets/${URLEncoder.encode(id, "UTF-8")}", "GET", token)
        try {
            if (conn.responseCode !in 200..299) throw PortalException(conn.errorText(), conn.responseCode)
            conn.inputStream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(16 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_PDF_BYTES) throw PortalException("Billett ist zu gross.")
                        out.write(buf, 0, n)
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    suspend fun delete(token: String, id: String) = withContext(Dispatchers.IO) {
        val conn = open("/api/tickets/${URLEncoder.encode(id, "UTF-8")}", "DELETE", token)
        try {
            if (conn.responseCode !in 200..299) throw PortalException(conn.errorText(), conn.responseCode)
        } finally {
            conn.disconnect()
        }
    }

    /** Signs this device out in the portal (best effort). */
    suspend fun logout(token: String) = withContext(Dispatchers.IO) {
        val conn = open("/api/logout", "POST", token)
        try { conn.responseCode } catch (_: Exception) { 0 } finally { conn.disconnect() }
    }
}
