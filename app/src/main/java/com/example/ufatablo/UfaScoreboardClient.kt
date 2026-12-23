package com.example.ufatablo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

enum class BoardType(val label: String, val path: String) {
    DEPARTURES("ВЫЛЕТ", "/scoreboard/"),
    ARRIVALS("ПРИЛЕТ", "/scoreboard/arrival/")
}

data class FlightItem(
    val flightNumber: String,
    val destinationOrOrigin: String,
    val route: String,
    val airline: String,
    val scheduledTime: String,
    val actualTime: String,
    val displayTime: String,
    val aircraftType: String,
    val terminal: String,
    val status: String
)

fun estimateSeatCapacity(aircraftRaw: String): String {
    val s = aircraftRaw.uppercase().replace(" ", "").replace("-", "")
    if (s.isBlank()) return ""
    return when {
        s.contains("737800") || s.contains("B738") || s.contains("738") -> "~189 мест"
        s.contains("737900") || s.contains("B739") || s.contains("739") -> "~215 мест"
        s.contains("737700") || s.contains("B737") || s.contains("73W") -> "~148 мест"
        s.contains("737500") || s.contains("735") -> "~126 мест"
        s.contains("737300") || s.contains("733") -> "~148 мест"
        s.contains("737MAX") || s.contains("7M8") -> "~189 мест"
        s.contains("321") -> "~220 мест"
        s.contains("320") -> "~180 мест"
        s.contains("319") -> "~144 места"
        s.contains("330200") || s.contains("332") -> "~290 мест"
        s.contains("330300") || s.contains("333") -> "~300 мест"
        s.contains("350") -> "~315 мест"
        s.contains("777300") || s.contains("77W") || s.contains("773") -> "~400 мест"
        s.contains("777200") || s.contains("772") -> "~310 мест"
        s.contains("767300") || s.contains("763") -> "~260 мест"
        s.contains("757200") || s.contains("752") -> "~200 мест"
        s.contains("SSJ") || s.contains("SU9") || s.contains("SUPERJET") || s.contains("RRJ") -> "~98 мест"
        s.contains("E195") || s.contains("E95") || s.contains("195") -> "~120 мест"
        s.contains("E190") || s.contains("E90") || s.contains("190") -> "~110 мест"
        s.contains("E170") || s.contains("E70") || s.contains("170") -> "~76 мест"
        s.contains("CRJ200") || s.contains("CR2") -> "~50 мест"
        s.contains("CRJ100") || s.contains("CR1") -> "~50 мест"
        s.contains("ATR72") || s.contains("AT7") -> "~70 мест"
        s.contains("ATR42") || s.contains("AT4") -> "~48 мест"
        s.contains("AN24") || s.contains("АН24") -> "~48 мест"
        s.contains("TU204") || s.contains("ТУ204") -> "~210 мест"
        s.contains("MC21") || s.contains("МС21") -> "~175 мест"
        else -> ""
    }
}

class UfaScoreboardClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    suspend fun fetchFlights(boardType: BoardType, dateIso: String): List<FlightItem> =
        withContext(Dispatchers.IO) {
            val formattedDate = runCatching {
                LocalDate.parse(dateIso).format(DateTimeFormatter.ofPattern("dd.MM.yyyy"))
            }.getOrDefault(dateIso)

            val url = "https://airportufa.ru${boardType.path}".toHttpUrl()
                .newBuilder()
                .addQueryParameter("filter_date", formattedDate)
                .build()

            val request = Request.Builder()
                .url(url)
                .header(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36"
                )
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("HTTP ${response.code} при загрузке ${boardType.label}")
                }
                val html = response.body?.string().orEmpty()
                parseHtml(html, boardType)
            }
        }

    private fun parseHtml(html: String, boardType: BoardType): List<FlightItem> {
        val doc = Jsoup.parse(html)
        val result = mutableListOf<FlightItem>()
        val timeRegex = Regex("""\b\d{2}:\d{2}\b""")

        val candidates = doc.select("div, li, tr").filter { el ->
            val text = el.text()
            text.contains("Номер рейса") && text.contains("Статус") && text.length in 35..750
        }

        for (block in candidates) {
            val text = block.text().replace(Regex("""\s+"""), " ").trim()
            val times = timeRegex.findAll(text).map { it.value }.toList()
            val scheduledTime = times.firstOrNull() ?: continue
            val actualTime = if (times.size > 1) times.last() else ""
            val displayTime = actualTime.ifEmpty { scheduledTime }

            val flightNumber = Regex("""Номер рейса\s+([A-ZА-Я0-9]{2}\s*\d{2,5})""")
                .find(text)?.groupValues?.getOrNull(1)?.trim() ?: continue

            val status = Regex("""Статус\s+([А-Яа-яЁёA-Za-z0-9\s-]+?)(?=\s+(?:Тип судна|Тип воздушного|Терминал|Время|Авиакомпания|Рейс совмещен|$))""")
                .find(text)?.groupValues?.getOrNull(1)?.trim() ?: "По расписанию"

            val aircraftType = Regex("""(?:Тип судна|Тип воздушного судна)\s+([A-Za-zА-Яа-я0-9\-/]+)""")
                .find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()

            val rawTerminal = Regex("""Терминал\s+([A-Za-zА-Яа-я0-9\-]+)""")
                .find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val terminal = if (rawTerminal.equals("Статус", ignoreCase = true) || rawTerminal == "-") "" else rawTerminal

            val airline = Regex("""Авиакомпания\s+([А-Яа-яЁёA-Za-z0-9\s\-\."«»]+?)(?=\s+(?:Номер рейса|Статус|Тип|Терминал|Время|$))""")
                .find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()

            val cityPart = text.substringBefore("Номер рейса")
                .replace(timeRegex, "")
                .replace(Regex("""\b[A-Z]{3}\b"""), "")
                .trim()
                .uppercase()

            if (cityPart.isNotEmpty()) {
                val route = if (boardType == BoardType.ARRIVALS) {
                    "$cityPart — УФА"
                } else {
                    "УФА — $cityPart"
                }
                result.add(
                    FlightItem(
                        flightNumber = flightNumber,
                        destinationOrOrigin = cityPart,
                        route = route,
                        airline = airline,
                        scheduledTime = scheduledTime,
                        actualTime = actualTime,
                        displayTime = displayTime,
                        aircraftType = aircraftType,
                        terminal = terminal,
                        status = status
                    )
                )
            }
        }
        return result.distinctBy { "${it.flightNumber}_${it.scheduledTime}" }
    }
}
