package com.example.ufatablo

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

data class CachedBoard(
    val updatedAtEpochMs: Long,
    val flights: List<FlightItem>
)

class ScoreboardCache(private val context: Context) {
    private fun fileFor(boardType: BoardType, dateIso: String): File {
        val dir = File(context.filesDir, "scoreboard_cache").apply { mkdirs() }
        return File(dir, "${boardType.name.lowercase()}_$dateIso.json")
    }

    fun save(boardType: BoardType, dateIso: String, flights: List<FlightItem>) {
        val root = JSONObject().apply {
            put("updatedAtEpochMs", System.currentTimeMillis())
            val arr = JSONArray()
            flights.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("flightNumber", item.flightNumber)
                        put("destinationOrOrigin", item.destinationOrOrigin)
                        put("route", item.route)
                        put("airline", item.airline)
                        put("scheduledTime", item.scheduledTime)
                        put("actualTime", item.actualTime)
                        put("displayTime", item.displayTime)
                        put("aircraftType", item.aircraftType)
                        put("terminal", item.terminal)
                        put("status", item.status)
                    }
                )
            }
            put("flights", arr)
        }
        fileFor(boardType, dateIso).writeText(root.toString(), Charsets.UTF_8)
    }

    fun load(boardType: BoardType, dateIso: String): CachedBoard? {
        val file = fileFor(boardType, dateIso)
        if (!file.exists()) return null

        return runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val updatedAt = root.optLong("updatedAtEpochMs", 0L)
            val arr = root.optJSONArray("flights") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val scheduled = obj.optString("scheduledTime")
                    val actual = obj.optString("actualTime")
                    add(
                        FlightItem(
                            flightNumber = obj.optString("flightNumber"),
                            destinationOrOrigin = obj.optString("destinationOrOrigin"),
                            route = obj.optString("route"),
                            airline = obj.optString("airline"),
                            scheduledTime = scheduled,
                            actualTime = actual,
                            displayTime = obj.optString("displayTime").ifEmpty { actual.ifEmpty { scheduled } },
                            aircraftType = obj.optString("aircraftType"),
                            terminal = obj.optString("terminal"),
                            status = obj.optString("status")
                        )
                    )
                }
            }
            CachedBoard(updatedAt, list)
        }.getOrNull()
    }
}

class ScoreboardSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val today = LocalDate.now()
        val dates = listOf(today.minusDays(1), today, today.plusDays(1))
            .map { it.format(DateTimeFormatter.ISO_LOCAL_DATE) }

        val client = UfaScoreboardClient()
        val cache = ScoreboardCache(applicationContext)

        return runCatching {
            var anySaved = false
            BoardType.entries.forEach { board ->
                dates.forEach { dateIso ->
                    val flights = client.fetchFlights(board, dateIso)
                    if (flights.isNotEmpty()) {
                        cache.save(board, dateIso, flights)
                        anySaved = true
                    }
                }
            }
            if (anySaved) Result.success() else Result.retry()
        }.getOrElse {
            Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_PERIODIC_NAME = "ufa_scoreboard_periodic_sync"
        private const val UNIQUE_ONETIME_NAME = "ufa_scoreboard_instant_sync"

        fun schedule(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<ScoreboardSyncWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_PERIODIC_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }

        fun syncNow(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val oneTime = OneTimeWorkRequestBuilder<ScoreboardSyncWorker>()
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                UNIQUE_ONETIME_NAME,
                ExistingWorkPolicy.REPLACE,
                oneTime
            )
        }
    }
}
