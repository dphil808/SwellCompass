package com.kauai.swellcompass

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

data class SwellTrain(
    val fromDeg: Int,
    val heightFt: Double,
    val periodS: Int
)

data class HourlyFrame(
    val isoTime: String,
    val epochMs: Long,
    val dateLabel: String,
    val timeLabel: String,
    val windFromDeg: Int,
    val windSpeedMph: Int,
    val tideHeightFt: Double,
    val tideRising: Boolean,
    val swells: List<SwellTrain>
)

object ForecastRepository {

    private const val PREFS_NAME = "swell_compass_widget_cache"
    private const val KEY_FRAMES_JSON = "frames_json_v2"
    private const val KEY_LAST_FETCH_MS = "last_fetch_ms"

    private val HST: TimeZone = TimeZone.getTimeZone("Pacific/Honolulu")

    // Exact 4 deep-water Kauai forecast coordinates matching the Swell Compass web app
    private const val LATS = "22.35,22.02,21.72,22.02"
    private const val LONS = "-159.52,-159.15,-159.52,-159.95"

    private const val MARINE_URL =
        "https://marine-api.open-meteo.com/v1/marine?latitude=$LATS&longitude=$LONS" +
            "&hourly=wave_height,wave_direction,wave_period,swell_wave_height,swell_wave_direction,swell_wave_period,wind_wave_height,wind_wave_direction,wind_wave_period" +
            "&length_unit=imperial&timezone=Pacific%2FHonolulu&forecast_days=5&cell_selection=sea"

    private const val WEATHER_URL =
        "https://api.open-meteo.com/v1/forecast?latitude=$LATS&longitude=$LONS" +
            "&hourly=wind_speed_10m,wind_direction_10m&wind_speed_unit=mph&timezone=Pacific%2FHonolulu&forecast_days=5"

    fun fetchAndCacheLiveForecast(context: Context): List<HourlyFrame> {
        return try {
            val marineRaw = httpGet(MARINE_URL)
            val weatherRaw = httpGet(WEATHER_URL)
            val tideMap = fetchNoaaNawiliwiliTides()
            val frames = parseOpenMeteo(marineRaw, weatherRaw, tideMap)
            if (frames.isNotEmpty()) {
                saveCache(context, frames)
                frames
            } else {
                loadCachedOrFallback(context)
            }
        } catch (_: Exception) {
            loadCachedOrFallback(context)
        }
    }

    private fun fetchNoaaNawiliwiliTides(): Map<String, Pair<Double, Boolean>> {
        return try {
            val ymdFmt = SimpleDateFormat("yyyyMMdd", Locale.US).apply { timeZone = HST }
            val beginDate = ymdFmt.format(Date())
            val noaaUrl =
                "https://api.tidesandcurrents.noaa.gov/api/prod/datagetter" +
                    "?product=predictions&application=kauai_surf_compass" +
                    "&begin_date=$beginDate&range=144&datum=MLLW&station=1611400" +
                    "&time_zone=lst_ldt&units=english&interval=h&format=json"
            val raw = httpGet(noaaUrl)
            val json = JSONObject(raw)
            val preds = json.optJSONArray("predictions") ?: return emptyMap()
            val map = HashMap<String, Pair<Double, Boolean>>(preds.length())
            for (i in 0 until preds.length()) {
                val p = preds.getJSONObject(i)
                val tStr = p.optString("t", "") // "yyyy-MM-dd HH:mm"
                val vCurr = p.optString("v", "").toDoubleOrNull() ?: continue
                val vNext = if (i + 1 < preds.length()) {
                    preds.getJSONObject(i + 1).optString("v", "").toDoubleOrNull() ?: vCurr
                } else {
                    vCurr
                }
                val isoKey = tStr.replace(" ", "T")
                map[isoKey] = Pair((vCurr * 100.0).roundToInt() / 100.0, vNext >= vCurr)
            }
            map
        } catch (_: Exception) {
            emptyMap()
        }
    }

    fun loadCachedOrFallback(context: Context): List<HourlyFrame> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_FRAMES_JSON, null)
        if (!raw.isNullOrBlank()) {
            try {
                val arr = JSONArray(raw)
                val list = ArrayList<HourlyFrame>(arr.length())
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val sArr = o.getJSONArray("swells")
                    val swells = ArrayList<SwellTrain>(sArr.length())
                    for (j in 0 until sArr.length()) {
                        val s = sArr.getJSONObject(j)
                        swells.add(
                            SwellTrain(
                                fromDeg = s.getInt("fromDeg"),
                                heightFt = s.getDouble("heightFt"),
                                periodS = s.getInt("periodS")
                            )
                        )
                    }
                    list.add(
                        HourlyFrame(
                            isoTime = o.getString("isoTime"),
                            epochMs = o.getLong("epochMs"),
                            dateLabel = o.getString("dateLabel"),
                            timeLabel = o.getString("timeLabel"),
                            windFromDeg = o.getInt("windFromDeg"),
                            windSpeedMph = o.getInt("windSpeedMph"),
                            tideHeightFt = o.optDouble("tideHeightFt", 1.0),
                            tideRising = o.optBoolean("tideRising", true),
                            swells = swells
                        )
                    )
                }
                if (list.isNotEmpty()) return list
            } catch (_: Exception) {
            }
        }
        return buildOfflineFallback()
    }

    fun getCurrentFrameIndex(frames: List<HourlyFrame>): Int {
        if (frames.isEmpty()) return 0
        val nowMs = System.currentTimeMillis()
        var bestIdx = 0
        var bestDiff = Long.MAX_VALUE
        for (i in frames.indices) {
            val diff = abs(frames[i].epochMs - nowMs)
            if (diff < bestDiff) {
                bestDiff = diff
                bestIdx = i
            }
        }
        return bestIdx
    }

    fun degToCompass(deg: Int): String {
        val dirs = arrayOf(
            "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
            "S", "SSW", "SW", "WSW", "W", "WNW", "NW", "NNW"
        )
        val idx = (((deg % 360) + 360) % 360 / 22.5 + 0.5).toInt() % 16
        return dirs[idx]
    }

    private fun saveCache(context: Context, frames: List<HourlyFrame>) {
        val arr = JSONArray()
        for (f in frames) {
            val o = JSONObject()
            o.put("isoTime", f.isoTime)
            o.put("epochMs", f.epochMs)
            o.put("dateLabel", f.dateLabel)
            o.put("timeLabel", f.timeLabel)
            o.put("windFromDeg", f.windFromDeg)
            o.put("windSpeedMph", f.windSpeedMph)
            o.put("tideHeightFt", f.tideHeightFt)
            o.put("tideRising", f.tideRising)
            val sArr = JSONArray()
            for (s in f.swells) {
                val so = JSONObject()
                so.put("fromDeg", s.fromDeg)
                so.put("heightFt", s.heightFt)
                so.put("periodS", s.periodS)
                sArr.put(so)
            }
            o.put("swells", sArr)
            arr.put(o)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putString(KEY_FRAMES_JSON, arr.toString())
            .putLong(KEY_LAST_FETCH_MS, System.currentTimeMillis())
            .apply()
    }

    private fun httpGet(urlStr: String): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10000
            readTimeout = 12000
            setRequestProperty("User-Agent", "SwellCompassAndroid/1.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) throw RuntimeException("HTTP $code")
            BufferedReader(InputStreamReader(conn.inputStream)).use { reader ->
                return reader.readText()
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun parseOpenMeteo(
        marineRaw: String,
        weatherRaw: String,
        tideMap: Map<String, Pair<Double, Boolean>>
    ): List<HourlyFrame> {
        val marineArr = JSONArray(marineRaw)
        val weatherArr = JSONArray(weatherRaw)
        if (marineArr.length() == 0) return emptyList()

        val firstHourly = marineArr.getJSONObject(0).getJSONObject("hourly")
        val times = firstHourly.getJSONArray("time")

        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = HST }
        val dateFmt = SimpleDateFormat("MMM d", Locale.US).apply { timeZone = HST }
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US).apply { timeZone = HST }

        val frames = ArrayList<HourlyFrame>(times.length())
        for (h in 0 until times.length()) {
            val iso = times.getString(h)
            val dt = isoFmt.parse(iso) ?: continue
            val epochMs = dt.time

            // Collect swell candidates across all 4 Kauai shores
            val rawSwells = ArrayList<SwellTrain>()
            for (c in 0 until marineArr.length()) {
                val hourly = marineArr.getJSONObject(c).getJSONObject("hourly")
                val swH = optDouble(hourly, "swell_wave_height", h)
                val swD = optDouble(hourly, "swell_wave_direction", h)
                val swP = optDouble(hourly, "swell_wave_period", h)
                val wH = optDouble(hourly, "wave_height", h)
                val wD = optDouble(hourly, "wave_direction", h)
                val wP = optDouble(hourly, "wave_period", h)

                val hVal = if (!swH.isNaN() && swH >= 0.8) swH else wH
                val dVal = if (!swH.isNaN() && swH >= 0.8 && !swD.isNaN()) swD else wD
                val pVal = if (!swH.isNaN() && swH >= 0.8 && !swP.isNaN()) swP else wP

                if (!hVal.isNaN() && !dVal.isNaN() && !pVal.isNaN() && hVal >= 0.8) {
                    rawSwells.add(
                        SwellTrain(
                            fromDeg = ((dVal.roundToInt() % 360) + 360) % 360,
                            heightFt = (hVal * 10.0).roundToInt() / 10.0,
                            periodS = pVal.roundToInt().coerceAtLeast(4)
                        )
                    )
                }

                // Also add wind wave if distinct and >= 1.5 ft
                val wwH = optDouble(hourly, "wind_wave_height", h)
                val wwD = optDouble(hourly, "wind_wave_direction", h)
                val wwP = optDouble(hourly, "wind_wave_period", h)
                if (!wwH.isNaN() && !wwD.isNaN() && !wwP.isNaN() && wwH >= 1.5) {
                    rawSwells.add(
                        SwellTrain(
                            fromDeg = ((wwD.roundToInt() % 360) + 360) % 360,
                            heightFt = (wwH * 10.0).roundToInt() / 10.0,
                            periodS = wwP.roundToInt().coerceAtLeast(4)
                        )
                    )
                }
            }

            val deduped = deduplicateSwells(rawSwells)

            // Average wind across the 4 coordinates
            var sumSpeed = 0.0
            var sumSin = 0.0
            var sumCos = 0.0
            var countW = 0
            for (c in 0 until weatherArr.length()) {
                val wh = weatherArr.getJSONObject(c).getJSONObject("hourly")
                val spd = optDouble(wh, "wind_speed_10m", h)
                val dir = optDouble(wh, "wind_direction_10m", h)
                if (!spd.isNaN() && !dir.isNaN()) {
                    sumSpeed += spd
                    val rad = Math.toRadians(dir)
                    sumSin += sin(rad)
                    sumCos += cos(rad)
                    countW++
                }
            }
            val windMph = if (countW > 0) (sumSpeed / countW).roundToInt() else 12
            val windDeg = if (countW > 0) {
                val ang = Math.toDegrees(kotlin.math.atan2(sumSin, sumCos))
                ((ang.roundToInt() % 360) + 360) % 360
            } else 65

            val tidePair = tideMap[iso] ?: fallbackTideAtHour(h)

            frames.add(
                HourlyFrame(
                    isoTime = iso,
                    epochMs = epochMs,
                    dateLabel = dateFmt.format(dt).uppercase(Locale.US),
                    timeLabel = timeFmt.format(dt),
                    windFromDeg = windDeg,
                    windSpeedMph = windMph,
                    tideHeightFt = tidePair.first,
                    tideRising = tidePair.second,
                    swells = deduped
                )
            )
        }
        return frames
    }

    private fun fallbackTideAtHour(h: Int): Pair<Double, Boolean> {
        val curr = 0.9 + 0.85 * sin(h * Math.PI / 6.21)
        val next = 0.9 + 0.85 * sin((h + 1) * Math.PI / 6.21)
        return Pair((curr * 10.0).roundToInt() / 10.0, next >= curr)
    }

    private fun deduplicateSwells(raw: List<SwellTrain>): List<SwellTrain> {
        val sorted = raw.sortedByDescending { it.heightFt * it.periodS }
        val kept = ArrayList<SwellTrain>()
        for (cand in sorted) {
            val isDup = kept.any { existing ->
                val diff = abs(existing.fromDeg - cand.fromDeg)
                val angDiff = if (diff > 180) 360 - diff else diff
                angDiff <= 35 && abs(existing.periodS - cand.periodS) <= 4
            }
            if (!isDup) {
                kept.add(cand)
            }
            if (kept.size >= 4) break
        }
        return kept
    }

    private fun optDouble(obj: JSONObject, key: String, index: Int): Double {
        if (!obj.has(key)) return Double.NaN
        val arr = obj.optJSONArray(key) ?: return Double.NaN
        if (index < 0 || index >= arr.length() || arr.isNull(index)) return Double.NaN
        return arr.optDouble(index, Double.NaN)
    }

    private fun buildOfflineFallback(): List<HourlyFrame> {
        val cal = Calendar.getInstance(HST).apply {
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val dateFmt = SimpleDateFormat("MMM d", Locale.US).apply { timeZone = HST }
        val timeFmt = SimpleDateFormat("h:mm a", Locale.US).apply { timeZone = HST }
        val isoFmt = SimpleDateFormat("yyyy-MM-dd'T'HH:mm", Locale.US).apply { timeZone = HST }

        val frames = ArrayList<HourlyFrame>(72)
        for (h in 0 until 72) {
            val dt = cal.time
            val phase = h / 12.0
            val nwHeight = (5.5 + 2.2 * sin(phase)).let { (it * 10.0).roundToInt() / 10.0 }
            val tradeHeight = (3.4 + 0.8 * cos(phase * 0.7)).let { (it * 10.0).roundToInt() / 10.0 }
            val tidePair = fallbackTideAtHour(h)
            frames.add(
                HourlyFrame(
                    isoTime = isoFmt.format(dt),
                    epochMs = dt.time,
                    dateLabel = dateFmt.format(dt).uppercase(Locale.US),
                    timeLabel = timeFmt.format(dt),
                    windFromDeg = 65 + (8 * sin(phase)).roundToInt(),
                    windSpeedMph = 12 + (4 * cos(phase)).roundToInt(),
                    tideHeightFt = tidePair.first,
                    tideRising = tidePair.second,
                    swells = listOf(
                        SwellTrain(fromDeg = 325, heightFt = nwHeight, periodS = 14),
                        SwellTrain(fromDeg = 70, heightFt = tradeHeight, periodS = 8),
                        SwellTrain(fromDeg = 195, heightFt = 2.1, periodS = 13)
                    )
                )
            )
            cal.add(Calendar.HOUR_OF_DAY, 1)
        }
        return frames
    }
}
