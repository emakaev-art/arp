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
    val s = aircraftRaw.uppercase()
        .replace(" ", "")
        .replace("-", "")
        .replace("Ё", "Е")
    if (s.isBlank()) return ""
    return when {
        // Sukhoi Superjet 100 (Сухой Суперджет, СУ-95, RRJ-95, SSJ-100)
        s.contains("СУХОЙ") || s.contains("СУПЕРДЖЕТ") || s.contains("СУ95") ||
        s.contains("SSJ") || s.contains("SU9") || s.contains("SUPERJET") || s.contains("RRJ") -> "~98 мест"

        // Boeing 737 (включая B-737-800)
        s.contains("737800") || s.contains("B738") || s.contains("738") -> "~189 мест"
        s.contains("737900") || s.contains("B739") || s.contains("739") -> "~215 мест"
        s.contains("737700") || s.contains("B737") || s.contains("73W") -> "~148 мест"
        s.contains("737500") || s.contains("735") -> "~126 мест"
        s.contains("737300") || s.contains("733") -> "~148 мест"
        s.contains("737MAX") || s.contains("7M8") || s.contains("7M9") -> "~189 мест"
        s.contains("БОИНГ737") || s.contains("BOEING737") -> "~189 мест"

        // Airbus A319 / A320 / A321
        s.contains("321") || s.contains("32Q") -> "~220 мест"
        s.contains("320") || s.contains("32N") -> "~180 мест"
        s.contains("319") -> "~144 места"
        s.contains("ЭЙРБАС") || s.contains("АЭРОБУС") || s.contains("AIRBUS") -> "~180 мест"

        // Широкофюзеляжные (A330, A350, B777, B767, B757)
        s.contains("330200") || s.contains("332") -> "~290 мест"
        s.contains("330300") || s.contains("333") || s.contains("330") -> "~300 мест"
        s.contains("350") || s.contains("359") -> "~315 мест"
        s.contains("777300") || s.contains("77W") || s.contains("773") -> "~400 мест"
        s.contains("777200") || s.contains("772") || s.contains("777") -> "~310 мест"
        s.contains("767") || s.contains("763") -> "~260 мест"
        s.contains("757") || s.contains("752") -> "~200 мест"

        // Embraer
        s.contains("E195") || s.contains("E95") || s.contains("195") -> "~120 мест"
        s.contains("E190") || s.contains("E90") || s.contains("190") || s.contains("ЭМБРАЕР") || s.contains("EMBRAER") -> "~110 мест"
        s.contains("E175") || s.contains("E75") || s.contains("175") -> "~88 мест"
        s.contains("E170") || s.contains("E70") || s.contains("170") -> "~76 мест"

        // Региональные и отечественные
        s.contains("CRJ200") || s.contains("CR2") || s.contains("CRJ100") || s.contains("CR1") || s.contains("CRJ") -> "~50 мест"
        s.contains("ATR72") || s.contains("AT7") || s.contains("АТР72") -> "~70 мест"
        s.contains("ATR42") || s.contains("AT4") || s.contains("АТР42") -> "~48 мест"
        s.contains("АН24") || s.contains("AN24") -> "~48 мест"
        s.contains("АН148") || s.contains("AN148") -> "~75 мест"
        s.contains("ЯК42") || s.contains("YK42") -> "~120 мест"
        s.contains("ТУ204") || s.contains("TU204") || s.contains("ТУ214") || s.contains("TU214") -> "~210 мест"
        s.contains("МС21") || s.contains("MC21") -> "~175 мест"
        s.contains("L410") || s.contains("Л410") -> "~19 мест"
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

            // На сайте airportufa.ru в шапке строки перед городом при двух временах:
            // первое время — расчётное/фактическое, второе — по расписанию (например: "01:19 00:05 ШАРМ-ЭЛЬ-ШЕЙХ")
            val headerPart = text.substringBefore("Номер рейса")
            val headerTimes = timeRegex.findAll(headerPart).map { it.value }.toList()
            if (headerTimes.isEmpty()) continue

            val scheduledTime: String
            val actualTime: String
            if (headerTimes.size >= 2) {
                actualTime = headerTimes[0]
                scheduledTime = headerTimes[1]
            } else {
                scheduledTime = headerTimes[0]
                actualTime = ""
            }
            val displayTime = actualTime.ifEmpty { scheduledTime }

            val flightNumber = Regex("""Номер рейса\s+([A-ZА-Я0-9]{2}\s*\d{2,5}[A-ZА-Я]?)""")
                .find(text)?.groupValues?.getOrNull(1)?.trim() ?: continue

            val status = Regex("""Статус\s+([А-Яа-яЁёA-Za-z0-9\s-]+?)(?=\s+(?:Тип судна|Тип воздушного|Терминал|Выход|Время|Авиакомпания|Рейс совмещен|$))""")
                .find(text)?.groupValues?.getOrNull(1)?.trim() ?: "По расписанию"

            val aircraftType = Regex(
                """(?:Тип судна|Тип воздушного судна)\s*:?\s*([A-Za-zА-Яа-яЁё0-9\s\-/]+?)(?=\s+(?:Терминал|Выход|Статус|Время|Авиакомпания|Номер рейса|Рейс совмещен|$))""",
                RegexOption.IGNORE_CASE
            ).find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()

            // На сайте написано: "Терминал вылета Терминал 2" или "Терминал прилета Терминал 1"
            val rawTerminal = Regex(
                """Терминал(?:\s+(?:прил[её]та|вылета))?\s*:?\s*(?:Терминал\s*)?([A-Za-zА-Яа-я0-9\-]+)""",
                RegexOption.IGNORE_CASE
            ).find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()

            val ignoredWords = setOf(
                "статус", "тип", "время", "авиакомпания", "рейс",
                "прилёта", "прилета", "вылета", "терминал", "выход", "-"
            )
            val terminal = if (rawTerminal.lowercase() in ignoredWords) "" else rawTerminal.uppercase()

            val airline = Regex("""Авиакомпания\s+([А-Яа-яЁёA-Za-z0-9\s\-\."«»]+?)(?=\s+(?:Номер рейса|Статус|Тип|Терминал|Выход|Время|$))""")
                .find(text)?.groupValues?.getOrNull(1)?.trim().orEmpty()

            val cityPart = headerPart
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
