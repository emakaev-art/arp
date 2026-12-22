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
    DEPARTURES("Вылет", "/scoreboard/"),
    ARRIVALS("Прилёт", "/scoreboard/arrival/")
}

data class FlightItem(
    val flightNumber: String,
    val destinationOrOrigin: String,
    val scheduledTime: String,
    val status: String
)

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

            val url = "https://www.airportufa.ru${boardType.path}".toHttpUrl()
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
                parseHtml(html)
            }
        }

    private fun parseHtml(html: String): List<FlightItem> {
        val doc = Jsoup.parse(html)
        val result = mutableListOf<FlightItem>()
        val timeRegex = Regex("""\b\d{2}:\d{2}\b""")

        val candidates = doc.select("div, li, tr").filter { el ->
            val text = el.text()
            text.contains("Номер рейса") && text.contains("Статус") && text.length in 35..600
        }

        for (block in candidates) {
            val text = block.text().replace(Regex("""\s+"""), " ").trim()
            val times = timeRegex.findAll(text).map { it.value }.toList()
            val scheduledTime = times.lastOrNull() ?: continue

            val flightNumber = Regex("""Номер рейса\s+([A-ZА-Я0-9]{2}\s*\d{2,5})""")
                .find(text)?.groupValues?.getOrNull(1)?.trim() ?: continue

            val status = Regex("""Статус\s+([А-Яа-яЁёA-Za-z\s-]+?)(?=\s+(?:Тип судна|Время в пути|Рейс совмещен|$))""")
                .find(text)?.groupValues?.getOrNull(1)?.trim() ?: "По расписанию"

            val cityPart = text.substringBefore("Номер рейса")
                .replace(timeRegex, "")
                .replace(Regex("""\b[A-Z]{3}\b"""), "")
                .trim()

            if (cityPart.isNotEmpty()) {
                result.add(
                    FlightItem(
                        flightNumber = flightNumber,
                        destinationOrOrigin = cityPart,
                        scheduledTime = scheduledTime,
                        status = status
                    )
                )
            }
        }
        return result.distinctBy { "${it.flightNumber}_${it.scheduledTime}" }
    }
}
