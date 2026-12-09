package com.shabbir.tvhome

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors

/** Current temperature from Open-Meteo (free, no account). Refreshed every 30 minutes. */
object Weather {
    @Volatile var tempC: Int? = null; private set
    @Volatile var code: Int = 0; private set
    @Volatile private var fetchedAt = 0L
    private val io = Executors.newSingleThreadExecutor()
    var onUpdate: (() -> Unit)? = null

    fun label(): String = tempC?.let { "${Prefs.city} $it°" } ?: "${Prefs.city} --°"

    fun refresh(force: Boolean = false) {
        if (!Prefs.weatherOn) return
        if (!force && System.currentTimeMillis() - fetchedAt < 30 * 60_000) return
        io.execute {
            try {
                val j = get("https://api.open-meteo.com/v1/forecast?latitude=${Prefs.lat}&longitude=${Prefs.lon}&current=temperature_2m,weather_code")
                val cur = j.getJSONObject("current")
                tempC = Math.round(cur.getDouble("temperature_2m")).toInt()
                code = cur.optInt("weather_code")
                fetchedAt = System.currentTimeMillis()
                onUpdate?.invoke()
            } catch (_: Exception) { }
        }
    }

    /** Look up a city name; returns true when found and saved. Blocking: call off the main thread. */
    fun setCity(name: String): Boolean = try {
        val j = get("https://geocoding-api.open-meteo.com/v1/search?count=1&name=" + URLEncoder.encode(name, "UTF-8"))
        val r = j.optJSONArray("results")?.optJSONObject(0)
        if (r == null) false else {
            Prefs.set("city", r.getString("name")); Prefs.set("lat", r.getDouble("latitude").toString()); Prefs.set("lon", r.getDouble("longitude").toString())
            fetchedAt = 0; refresh(true); true
        }
    } catch (_: Exception) { false }

    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8000; c.readTimeout = 8000
        c.setRequestProperty("User-Agent", "TvHome/1.0")
        return c.inputStream.use { JSONObject(it.readBytes().toString(Charsets.UTF_8)) }
    }
}
