package dev.devin.tvscreensaver

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The weather, from Open-Meteo (no account or key), for a location rounded to a tenth of a degree (about 10 km).
 * Adapted from ~/code/android/launcher's Weather.kt.
 */
data class Weather(
    val temperature: Int,
    /** WMO weather code, as Open-Meteo gives it. */
    val code: Int,
    val day: Boolean,
    val high: Int?,
    val low: Int?,
    /** "Rain until 5 PM", "Storms likely around 3 PM", or null when the next hours look dry. */
    val rain: String?,
    /** The same in Celsius, when the rest is in Fahrenheit. */
    val celsius: Celsius? = null,
)

data class Celsius(val temperature: Int, val high: Int?, val low: Int?)

/** Kinds of sky, enough to pick an icon and a word. */
enum class Sky(val label: String) {
    Clear("Clear"), PartlyCloudy("Partly cloudy"), Cloudy("Cloudy"), Fog("Fog"),
    Drizzle("Drizzle"), Rain("Rain"), Snow("Snow"), Storm("Thunderstorm"),
}

fun sky(code: Int): Sky = when (code) {
    0, 1 -> Sky.Clear
    2 -> Sky.PartlyCloudy
    3 -> Sky.Cloudy
    45, 48 -> Sky.Fog
    in 51..57 -> Sky.Drizzle
    in 61..67, in 80..82 -> Sky.Rain
    in 71..77, 85, 86 -> Sky.Snow
    in 95..99 -> Sky.Storm
    else -> Sky.Cloudy
}

private fun rainy(code: Int) = sky(code) in setOf(Sky.Drizzle, Sky.Rain, Sky.Storm)

/** Rounds to a tenth of a degree: the only precision that leaves the TV. */
fun rough(degrees: Double) = (degrees * 10).roundToInt() / 10.0

fun weatherUrl(lat: Double, lon: Double, fahrenheit: Boolean) =
    "https://api.open-meteo.com/v1/forecast?latitude=${rough(lat)}&longitude=${rough(lon)}" +
        "&current=temperature_2m,weather_code,is_day&hourly=precipitation_probability,weather_code" +
        "&daily=temperature_2m_max,temperature_2m_min&forecast_days=2&timezone=auto" +
        if (fahrenheit) "&temperature_unit=fahrenheit" else ""

/** Reads Open-Meteo's answer; times in it are local to the place, as [now] is. */
fun parseWeather(json: String, now: ZonedDateTime, is24h: Boolean = false): Weather {
    val root = JSONObject(json)
    val current = root.getJSONObject("current")
    val code = current.getInt("weather_code")
    val hours = buildList {
        val hourly = root.optJSONObject("hourly") ?: return@buildList
        val times = hourly.getJSONArray("time")
        val chance = hourly.getJSONArray("precipitation_probability")
        val codes = hourly.getJSONArray("weather_code")
        for (i in 0 until times.length()) add(Hour(LocalDateTime.parse(times.getString(i)), chance.optInt(i, 0), codes.optInt(i, 0)))
    }
    val daily = root.optJSONObject("daily")
    fun today(key: String) = daily?.optJSONArray(key)?.optDouble(0)?.takeIf { !it.isNaN() }
    val high = today("temperature_2m_max")
    val low = today("temperature_2m_min")
    fun celsius(f: Double) = ((f - 32) / 1.8).roundToInt()
    val degrees = current.getDouble("temperature_2m")
    val fahrenheit = root.optJSONObject("current_units")?.optString("temperature_2m") == "°F"
    return Weather(
        degrees.roundToInt(), code, current.optInt("is_day", 1) == 1,
        high?.roundToInt(), low?.roundToInt(), rainNote(hours, code, now, is24h),
        if (fahrenheit) Celsius(celsius(degrees), high?.let(::celsius), low?.let(::celsius)) else null,
    )
}

data class Hour(val at: LocalDateTime, val chance: Int, val code: Int)

/**
 * Storming or raining now: until when. Otherwise the first likely-wet hour in the next 8, if any. A storm on its way is
 * told before rain, even while it's raining.
 */
fun rainNote(hours: List<Hour>, code: Int, now: ZonedDateTime, is24h: Boolean = false): String? {
    val here = now.toLocalDateTime()
    val ahead = hours.filter { it.at.isAfter(here.minusHours(1)) && it.at.isBefore(here.plusHours(8)) }
    fun wet(h: Hour) = h.chance >= 50 || (rainy(h.code) && h.chance >= 30)
    fun clock(t: LocalDateTime) = DateTimeFormatter.ofPattern(if (is24h) "H:mm" else "h a", Locale.US).format(t)
    fun stormy(h: Hour) = sky(h.code) == Sky.Storm && h.chance >= 30
    val later = ahead.filter { it.at.isAfter(here) }
    if (sky(code) == Sky.Storm) {
        val over = later.firstOrNull { !stormy(it) } ?: return "Storms for a while"
        return "Storms until ${clock(over.at)}"
    }
    later.firstOrNull(::stormy)?.let { return "Storms likely around ${clock(it.at)}" }
    if (rainy(code)) {
        val dry = later.firstOrNull { !wet(it) } ?: return "Rain for a while"
        return "Rain until ${clock(dry.at)}"
    }
    val first = later.firstOrNull(::wet) ?: return null
    return "Rain likely around ${clock(first.at)}"
}

/** Fetches the raw answer. Call off the main thread; throws when offline. */
fun fetchWeather(lat: Double, lon: Double, fahrenheit: Boolean): String {
    val c = URL(weatherUrl(lat, lon, fahrenheit)).openConnection() as HttpURLConnection
    try {
        c.connectTimeout = 10_000
        c.readTimeout = 15_000
        c.setRequestProperty("User-Agent", "tv-screensaver")
        if (c.responseCode != 200) error("weather: HTTP ${c.responseCode}")
        return c.inputStream.bufferedReader().readText()
    } finally {
        c.disconnect()
    }
}

/** How long a fetched forecast stands before asking again. */
const val WEATHER_FRESH_MS = 30 * 60_000L
