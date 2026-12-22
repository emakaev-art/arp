package com.example.ufatablo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.util.concurrent.TimeUnit

enum class BoardType(val label: String, val path: String) {
    DEPARTURES("Вылет", "/departures"),
    ARRIVALS("Прилёт", "/arrivals")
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
            val baseUrl = "https://airportufa.ru${boardType.path}".toHttpUrl()
            val url = baseUrl.newBuilder()
                .addQueryParameter("date", dateIso)
                .build()

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Android 17; Mobile)")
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
        val rows = doc.select("table tr, .scoreboard-row, .flight-row")
        val result = mutableListOf<FlightItem>()

        for (row in rows) {
            val cells = row.select("td, .cell, span, div")
                .map { it.text().trim() }
                .filter { it.isNotEmpty() }

            if (cells.size >= 3) {
                val flight = cells.getOrElse(0) { "" }
                val city = cells.getOrElse(1) { "" }
                val time = cells.getOrElse(2) { "" }
                val status = cells.getOrElse(3) { "По расписанию" }

                if (flight.any { it.isDigit() } && time.contains(":")) {
                    result.add(
                        FlightItem(
                            flightNumber = flight,
                            destinationOrOrigin = city,
                            scheduledTime = time,
                            status = status
                        )
                    )
                }
            }
        }
        return result.distinct()
    }
}
