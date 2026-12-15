package com.lightticket.sbb.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Client for the free Swiss public-transport API at transport.opendata.ch.
 * No API key required. Kept dependency-free (HttpURLConnection + org.json) to
 * respect the SDK's restrictions on third-party libraries.
 */
object TransportApi {

    private const val BASE = "https://transport.opendata.ch/v1"

    // The API returns ISO timestamps like "2026-07-20T14:32:00+0200".
    private val isoParser = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.ROOT)
    private val hhmm = SimpleDateFormat("HH:mm", Locale.ROOT).apply {
        timeZone = TimeZone.getTimeZone("Europe/Zurich")
    }

    // SimpleDateFormat is not thread-safe; connection and board requests may run at once.
    private fun fmtTime(iso: String?): String {
        if (iso.isNullOrBlank()) return "--:--"
        return try { synchronized(this) { hhmm.format(isoParser.parse(iso)!!) } } catch (_: Exception) { "--:--" }
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")

    private suspend fun getJson(url: String): JSONObject = withContext(Dispatchers.IO) {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }

    /**
     * Station suggestions for autocomplete, with ids. Only real stops (entries
     * with an id); the API also returns addresses and POIs without one.
     */
    suspend fun locations(query: String): List<Station> {
        if (query.trim().length < 2) return emptyList()
        val json = getJson("$BASE/locations?type=station&query=${enc(query.trim())}")
        val arr = json.optJSONArray("stations") ?: return emptyList()
        return (0 until arr.length())
            .mapNotNull { arr.optJSONObject(it) }
            .mapNotNull { o ->
                val id = o.optString("id").takeIf { o.has("id") && !o.isNull("id") && it.isNotBlank() }
                val name = o.optString("name")
                if (id == null || name.isBlank()) null else Station(id, name)
            }
            .distinctBy { it.id }
            .take(7)
    }

    /** Connection search from → to. `isArrival` treats time as arrival time. */
    suspend fun connections(
        from: String,  // station id (preferred) or name
        to: String,
        date: String,
        time: String,
        isArrival: Boolean,
    ): List<Connection> {
        val url = buildString {
            append("$BASE/connections?from=${enc(from)}&to=${enc(to)}&limit=6")
            if (date.isNotBlank()) append("&date=${enc(date)}")
            if (time.isNotBlank()) append("&time=${enc(time)}")
            append("&isArrivalTime=${if (isArrival) 1 else 0}")
        }
        val arr = getJson(url).optJSONArray("connections") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val c = arr.optJSONObject(i) ?: return@mapNotNull null
            val f = c.optJSONObject("from")
            val t = c.optJSONObject("to")
            val legs = c.optJSONArray("sections")?.let { secs ->
                (0 until secs.length()).mapNotNull { j ->
                    val jr = secs.optJSONObject(j)?.optJSONObject("journey") ?: return@mapNotNull null
                    val label = (jr.optString("category") + jr.optString("number")).trim()
                    if (label.isBlank()) null else Leg(label)
                }
            } ?: emptyList()
            val head = stop(f, "departure") // same platform rule as in the details
            Connection(
                departure = fmtTime(f?.optString("departure")),
                arrival = fmtTime(t?.optString("arrival")),
                depDelay = f?.optInt("delay", 0) ?: 0,
                platform = head.platform,
                destination = t?.optJSONObject("station")?.optString("name").orEmpty(),
                durationMin = parseDuration(c.optString("duration")),
                transfers = c.optInt("transfers", 0),
                legs = if (legs.isEmpty()) listOf(Leg("Fussweg")) else legs,
                origin = f?.optJSONObject("station")?.optString("name").orEmpty(),
                sections = c.optJSONArray("sections")?.let { parseSections(it) } ?: emptyList(),
                platformChanged = head.platformChanged,
            )
        }
    }

    private fun str(o: JSONObject?, key: String): String =
        if (o == null || !o.has(key) || o.isNull(key)) "" else o.optString(key)

    /** A checkpoint ("departure", "arrival" or a passList entry) as a [Stop]. */
    private fun stop(cp: JSONObject?, timeKey: String): Stop {
        val planned = str(cp, "platform")
        val live = str(cp?.optJSONObject("prognosis"), "platform")
        val name = str(cp?.optJSONObject("station"), "name").ifBlank { str(cp?.optJSONObject("location"), "name") }
        val time = str(cp, timeKey).ifBlank { str(cp, if (timeKey == "departure") "arrival" else "departure") }
        return Stop(
            name = name,
            time = fmtTime(time),
            delay = if (cp == null || cp.isNull("delay")) 0 else cp.optInt("delay", 0),
            platform = live.ifBlank { planned },
            platformChanged = live.isNotBlank() && planned.isNotBlank() && live != planned,
        )
    }

    private fun parseSections(secs: JSONArray): List<Section> =
        (0 until secs.length()).mapNotNull { i ->
            val s = secs.optJSONObject(i) ?: return@mapNotNull null
            val dep = stop(s.optJSONObject("departure"), "departure")
            val arr = stop(s.optJSONObject("arrival"), "arrival")
            val jr = if (s.isNull("journey")) null else s.optJSONObject("journey")
            if (jr == null) {
                val w = if (s.isNull("walk")) null else s.optJSONObject("walk")
                val secsWalk = w?.optInt("duration", 0) ?: 0
                Section(
                    walk = true, line = "", direction = "", departure = dep, arrival = arr,
                    passes = emptyList(), walkMin = (secsWalk + 59) / 60,
                )
            } else {
                val pl = jr.optJSONArray("passList")
                val passes = if (pl == null || pl.length() <= 2) emptyList() else
                    (1 until pl.length() - 1).mapNotNull { k ->
                        val p = pl.optJSONObject(k) ?: return@mapNotNull null
                        if (str(p, "departure").isBlank() && str(p, "arrival").isBlank()) null
                        else stop(p, "departure")
                    }.filter { it.name.isNotBlank() }
                Section(
                    walk = false,
                    line = (str(jr, "category") + str(jr, "number")).trim().ifBlank { str(jr, "name") },
                    direction = str(jr, "to"),
                    departure = dep, arrival = arr, passes = passes, walkMin = 0,
                )
            }
        }

    /** Live departure board for a station. */
    suspend fun stationboard(station: Station): Pair<String, List<Departure>> {
        val json = getJson("$BASE/stationboard?id=${enc(station.id)}&limit=14")
        val name = json.optJSONObject("station")?.optString("name").orEmpty()
        val arr = json.optJSONArray("stationboard") ?: return name to emptyList()
        val list = (0 until arr.length()).mapNotNull { i ->
            val s = arr.optJSONObject(i) ?: return@mapNotNull null
            val stop = s.optJSONObject("stop")
            Departure(
                time = fmtTime(stop?.optString("departure")),
                delay = if (stop == null || stop.isNull("delay")) 0 else stop.optInt("delay", 0),
                line = (s.optString("category") + s.optString("number")).trim()
                    .ifBlank { s.optString("name") },
                destination = s.optString("to"),
                platform = str(stop?.optJSONObject("prognosis"), "platform").ifBlank { str(stop, "platform") },
            )
        }
        return name to list
    }

    /** Parse the API duration format "00d02:15:00" into total minutes. */
    private fun parseDuration(dur: String?): Int {
        val m = Regex("""(\d+)d(\d+):(\d+):""").find(dur ?: "") ?: return 0
        val (d, h, min) = m.destructured
        return d.toInt() * 24 * 60 + h.toInt() * 60 + min.toInt()
    }
}
