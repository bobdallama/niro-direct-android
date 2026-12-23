package io.github.bobdallama.nirodirect

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/** The temperature outside, from the free Open-Meteo forecast. Only asked for if the person turned it on. */
object Weather {
    /** Rounds the position to about half a mile. Nothing else about the car or the person is sent. */
    fun address(s: Spot) = String.format(Locale.US, "https://api.open-meteo.com/v1/forecast?latitude=%.2f&longitude=%.2f&current=temperature_2m", s.lat, s.lon)

    /** In °C. */
    fun read(json: String): Double? = runCatching { JSONObject(json) }.getOrNull()?.at("current.temperature_2m").number()

    fun download(address: String): String {
        val c = URL(address).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.setRequestProperty("User-Agent", "NiroDirect")
            if (c.responseCode != 200) throw IOException("Open-Meteo returned ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally {
            c.disconnect()
        }
    }
}
