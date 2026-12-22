package com.example.ufatablo

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

private val DarkHeaderBg = Color(0xFF1E2225)
private val TealAccent = Color(0xFF1BA39C)
private val StatusGreen = Color(0xFF289672)
private val StatusAmber = Color(0xFFE5A922)
private val StatusRed = Color(0xFFD64541)
private val StatusGray = Color(0xFF8C969E)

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

@Composable
private fun ScoreboardScreen(
    client: UfaScoreboardClient,
    cache: ScoreboardCache
) {
    val scope = rememberCoroutineScope()
    var selectedBoard by remember { mutableStateOf(BoardType.ARRIVALS) }
    var selectedDayOffset by remember { mutableIntStateOf(0) } // -1 Вчера, 0 Сегодня, +1 Завтра

    val dateIso = remember(selectedDayOffset) {
        LocalDate.now().plusDays(selectedDayOffset.toLong())
            .format(DateTimeFormatter.ISO_LOCAL_DATE)
    }

    var flights by remember { mutableStateOf<List<FlightItem>>(emptyList()) }
    var updatedAt by remember { mutableStateOf<Long?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var selectedFlight by remember { mutableStateOf<FlightItem?>(null) }

    fun refresh(forceNetwork: Boolean) {
        val cached = cache.load(selectedBoard, dateIso)
        if (cached != null) {
            flights = cached.flights
            updatedAt = cached.updatedAtEpochMs
        } else {
            flights = emptyList()
            updatedAt = null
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
                }
            }.onFailure { err ->
                if (flights.isEmpty()) {
                    errorMessage = err.message ?: "Нет подключения к интернету"
                }
            }
            isLoading = false
        }
    }

    LaunchedEffect(selectedBoard, selectedDayOffset) {
        refresh(forceNetwork = true)
    }

    val dayTabs = listOf(
        -1 to "ВЧЕРА",
        0 to "СЕГОДНЯ",
        1 to "ЗАВТРА"
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.White)
    ) {
        // Тёмная верхняя шапка
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(DarkHeaderBg)
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "УФА",
                    color = Color.White,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    BoardType.entries.forEach { board ->
                        val selected = selectedBoard == board
                        Row(
                            modifier = Modifier
                                .clickable { selectedBoard = board }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioCircle(selected = selected)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = board.label,
                                color = if (selected) Color.White else Color(0xFFB0B7BD),
                                fontSize = 14.sp,
                                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                            )
                        }
                    }
                }

                IconButton(onClick = { refresh(forceNetwork = true) }) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "Обновить",
                        tint = Color.White,
                        modifier = Modifier.size(26.dp)
                    )
                }
            }

            // Вкладки ВЧЕРА / СЕГОДНЯ / ЗАВТРА
            Row(modifier = Modifier.fillMaxWidth()) {
                dayTabs.forEach { (offset, title) ->
                    val isSelected = selectedDayOffset == offset
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { selectedDayOffset = offset }
                            .padding(top = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = title,
                            color = if (isSelected) TealAccent else Color(0xFFB0B7BD),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(3.dp)
                                .background(if (isSelected) TealAccent else Color.Transparent)
                        )
                    }
                }
            }
        }

        if (isLoading) {
            LinearProgressIndicator(
                modifier = Modifier.fillMaxWidth(),
                color = TealAccent
            )
        }

        // Тонкая полоска статуса кэша (офлайн-режим)
        updatedAt?.let { ms ->
            val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
            Text(
                text = "Кэш от ${fmt.format(Date(ms))}",
                color = StatusGray,
                fontSize = 11.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF5F6F7))
                    .padding(horizontal = 16.dp, vertical = 3.dp)
            )
        }

        errorMessage?.let { msg ->
            Text(
                text = msg,
                color = StatusRed,
                fontSize = 14.sp,
                modifier = Modifier.padding(16.dp)
            )
        }

        // Список рейсов
        LazyColumn(modifier = Modifier.fillMaxSize()) {
            items(flights) { item ->
                FlightRow(
                    item = item,
                    onClick = { selectedFlight = item }
                )
                HorizontalDivider(
                    thickness = 0.8.dp,
                    color = Color(0xFFE5E7E9)
                )
            }
        }
    }

    // Всплывающая карточка деталей рейса (как на 2-м скриншоте)
    selectedFlight?.let { flight ->
        FlightDetailsDialog(
            flight = flight,
            onDismiss = { selectedFlight = null }
        )
    }
}

@Composable
private fun RadioCircle(selected: Boolean) {
    Box(
        modifier = Modifier
            .size(18.dp)
            .clip(CircleShape)
            .border(
                width = 2.dp,
                color = if (selected) TealAccent else Color(0xFFB0B7BD),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(TealAccent)
            )
        }
    }
}

@Composable
private fun FlightRow(
    item: FlightItem,
    onClick: () -> Unit
) {
    val subLine = listOf(item.flightNumber, item.airline)
        .filter { it.isNotBlank() }
        .joinToString(" ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "${item.displayTime} ${item.destinationOrOrigin}",
                color = Color(0xFF2C3135),
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subLine,
                color = Color(0xFF687076),
                fontSize = 14.sp
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        Text(
            text = item.status.uppercase(),
            color = statusColor(item.status),
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.End
        )
    }
}

private fun statusColor(status: String): Color {
    val s = status.lowercase()
    return when {
        s.contains("прилетел") || s.contains("вылетел") || s.contains("посадка") -> StatusGreen
        s.contains("задерж") -> StatusAmber
        s.contains("отмен") -> StatusRed
        else -> StatusGray
    }
}

@Composable
private fun FlightDetailsDialog(
    flight: FlightItem,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = Color.White,
            shadowElevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onDismiss)
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                DetailBlock(label = "Маршрут:", value = flight.route)
                DetailBlock(label = "Номер рейса:", value = flight.flightNumber)
                if (flight.airline.isNotBlank()) {
                    DetailBlock(label = "Авиакомпания:", value = flight.airline)
                }
                DetailBlock(label = "Время по расписанию:", value = flight.scheduledTime)
                if (flight.actualTime.isNotBlank() && flight.actualTime != flight.scheduledTime) {
                    DetailBlock(label = "Время фактическое:", value = flight.actualTime)
                }
                if (flight.aircraftType.isNotBlank()) {
                    DetailBlock(label = "Тип воздушного судна:", value = flight.aircraftType)
                }
                if (flight.terminal.isNotBlank()) {
                    DetailBlock(label = "Терминал:", value = flight.terminal)
                }
                DetailBlock(label = "Статус:", value = flight.status)
            }
        }
    }
}

@Composable
private fun DetailBlock(label: String, value: String) {
    Column {
        Text(
            text = label,
            color = Color(0xFF555B60),
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = value,
            color = Color(0xFF2C3135),
            fontSize = 16.sp
        )
    }
}
