package com.example.ufatablo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ScoreboardSyncWorker.schedule(this)

        val client = UfaScoreboardClient()
        val cache = ScoreboardCache(this)

        setContent {
            MaterialTheme {
                ScoreboardScreen(client = client, cache = cache)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ScoreboardScreen(
    client: UfaScoreboardClient,
    cache: ScoreboardCache
) {
    val scope = rememberCoroutineScope()
    var selectedBoard by remember { mutableStateOf(BoardType.DEPARTURES) }
    val dateIso = remember { LocalDate.now().format(DateTimeFormatter.ISO_LOCAL_DATE) }

    var flights by remember { mutableStateOf<List<FlightItem>>(emptyList()) }
    var updatedAt by remember { mutableStateOf<Long?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun refresh(forceNetwork: Boolean) {
        val cached = cache.load(selectedBoard, dateIso)
        if (cached != null) {
            flights = cached.flights
            updatedAt = cached.updatedAtEpochMs
        }
        if (!forceNetwork && cached != null) return

        scope.launch {
            isLoading = true
            errorMessage = null
            runCatching {
                client.fetchFlights(selectedBoard, dateIso)
            }.onSuccess { fresh ->
                if (fresh.isNotEmpty()) {
                    flights = fresh
                    cache.save(selectedBoard, dateIso, fresh)
                    updatedAt = System.currentTimeMillis()
                } else if (cached == null) {
                    flights = emptyList()
                }
            }.onFailure { err ->
                errorMessage = err.message ?: "Ошибка обновления"
            }
            isLoading = false
        }
    }

    LaunchedEffect(selectedBoard) {
        refresh(forceNetwork = true)
    }

    val updatedText = updatedAt?.let { ms ->
        val fmt = SimpleDateFormat("HH:mm", Locale.getDefault())
        "Кэш: ${fmt.format(Date(ms))}"
    } ?: "Кэш пуст"

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("UFA · $dateIso") },
                actions = {
                    TextButton(onClick = { refresh(forceNetwork = true) }) {
                        Text("Обновить")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BoardType.entries.forEach { board ->
                    FilterChip(
                        selected = selectedBoard == board,
                        onClick = { selectedBoard = board },
                        label = { Text(board.label) }
                    )
                }
            }

            Text(
                text = updatedText,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )

            if (isLoading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            errorMessage?.let { msg ->
                Text(
                    text = msg,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(16.dp)
                )
            }

            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxSize()
            ) {
                items(flights) { item ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "${item.flightNumber} · ${item.destinationOrOrigin}",
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = item.status,
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                            Text(
                                text = item.scheduledTime,
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                }
            }
        }
    }
}
