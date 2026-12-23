package com.example.ufatablo

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.delay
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
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var selectedBoard by remember { mutableStateOf(BoardType.ARRIVALS) }
    var selectedDayOffset by remember { mutableIntStateOf(0) }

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

    // 1. Обновление при смене вкладки
    LaunchedEffect(selectedBoard, selectedDayOffset) {
        refresh(forceNetwork = true)
    }

    // 2. Периодическое автообновление каждые 10 минут, пока экран открыт
    LaunchedEffect(selectedBoard, selectedDayOffset) {
        while (true) {
            delay(10 * 60 * 1000L)
            refresh(forceNetwork = true)
        }
    }

    // 3. Обновление при возврате в приложение, если кэш старше 10 минут
    DisposableEffect(lifecycleOwner, selectedBoard, selectedDayOffset) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                val last = updatedAt ?: 0L
                if (System.currentTimeMillis() - last > 10 * 60 * 1000L) {
                    refresh(forceNetwork = true)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 4. Мгновенное обновление при появлении интернета (Wi-Fi или мобильного)
    DisposableEffect(context, selectedBoard, selectedDayOffset) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                ScoreboardSyncWorker.syncNow(context)
                scope.launch {
                    delay(1200L)
                    refresh(forceNetwork = true)
                }
            }
        }
        runCatching { cm.registerNetworkCallback(request, callback) }
        onDispose { runCatching { cm.unregisterNetworkCallback(callback) } }
    }

    val dayTabs = listOf(
        -1 to "ВЧЕРА",
        0 to "СЕГОДНЯ",
        1 to "ЗАВТРА"
    )

    val bottomSystemPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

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
                    .padding(horizontal = 14.dp, vertical = 8.dp),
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
                                fontSize = 15.sp,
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
                            .padding(top = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = title,
                            color = if (isSelected) TealAccent else Color(0xFFB0B7BD),
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center
                        )
                        Spacer(modifier = Modifier.height(8.dp))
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

        updatedAt?.let { ms ->
            val fmt = SimpleDateFormat("dd.MM HH:mm", Locale.getDefault())
            Text(
                text = "Обновлено: ${fmt.format(Date(ms))}",
                color = StatusGray,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFF5F6F7))
                    .padding(horizontal = 14.dp, vertical = 3.dp)
            )
        }

        errorMessage?.let { msg ->
            Text(
                text = msg,
                color = StatusRed,
                fontSize = 14.sp,
                modifier = Modifier.padding(14.dp)
            )
        }

        // Список рейсов с отступом снизу, чтобы системные кнопки не перекрывали последний рейс
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = bottomSystemPadding + 24.dp)
        ) {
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
    val hasChangedTime = item.actualTime.isNotBlank() && item.actualTime != item.scheduledTime
    val seatsInfo = remember(item.aircraftType) { estimateSeatCapacity(item.aircraftType) }

    val aircraftDisplay = buildString {
        if (item.aircraftType.isNotBlank()) {
            append(item.aircraftType)
            if (seatsInfo.isNotEmpty()) append(" ($seatsInfo)")
        }
    }

    val detailsLine = listOf(item.flightNumber, item.airline, aircraftDisplay)
        .filter { it.isNotBlank() }
        .joinToString(" • ")

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            // Строка 1: Время (с зачёркнутым старым при переносе) + Полный маршрут
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (hasChangedTime) {
                    Text(
                        text = item.scheduledTime,
                        color = StatusGray,
                        fontSize = 15.sp,
                        textDecoration = TextDecoration.LineThrough
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = item.actualTime,
                        color = StatusAmber,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                } else {
                    Text(
                        text = item.scheduledTime,
                        color = Color(0xFF1E2225),
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Text(
                    text = item.route.ifBlank { item.destinationOrOrigin },
                    color = Color(0xFF1E2225),
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(3.dp))

            // Строка 2: Номер рейса, авиакомпания, самолёт и вместимость
            Text(
                text = detailsLine,
                color = Color(0xFF555B60),
                fontSize = 14.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Spacer(modifier = Modifier.width(8.dp))

        // Правая колонка: Статус + Бейдж терминала (если назначен)
        Column(horizontalAlignment = Alignment.End) {
            Text(
                text = item.status.uppercase(),
                color = statusColor(item.status),
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.End
            )
            if (item.terminal.isNotBlank()) {
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "Терм. ${item.terminal}",
                    color = Color(0xFF1E2225),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .background(Color(0xFFECEFF1), RoundedCornerShape(4.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp)
                )
            }
        }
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
    val seats = estimateSeatCapacity(flight.aircraftType)
    val fullAircraft = if (seats.isNotEmpty()) "${flight.aircraftType} ($seats)" else flight.aircraftType

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            color = Color.White,
            shadowElevation = 8.dp,
            shape = RoundedCornerShape(8.dp)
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
                if (fullAircraft.isNotBlank()) {
                    DetailBlock(label = "Тип воздушного судна:", value = fullAircraft)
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
