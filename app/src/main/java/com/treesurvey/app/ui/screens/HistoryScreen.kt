package com.treesurvey.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.domain.model.MeasurementMode
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.HistoryViewModel
import java.text.SimpleDateFormat
import java.util.*

@Composable
fun HistoryScreen(
    viewModel: HistoryViewModel,
    onBack: () -> Unit
) {
    val measurements by viewModel.measurements.collectAsState()
    val filterMode   by viewModel.filterMode.collectAsState()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {

            // ── Top bar ───────────────────────────────────────────────
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(BgSurface)
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, null, tint = TextPrimary)
                    }
                    Text(
                        "Measurement History",
                        style = MaterialTheme.typography.titleLarge,
                        color = TextPrimary
                    )
                }
            }

            // ── Filter chips ──────────────────────────────────────────
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                item {
                    SiviFilterChip(selected = filterMode == null, label = "All") {
                        viewModel.setFilter(null)
                    }
                }
                items(MeasurementMode.values().toList()) { mode ->
                    SiviFilterChip(selected = filterMode == mode, label = mode.displayName) {
                        viewModel.setFilter(mode)
                    }
                }
            }

            // ── Content ───────────────────────────────────────────────
            if (measurements.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(80.dp)
                                .clip(CircleShape)
                                .background(BgSurface),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Default.FormatListBulleted, null, Modifier.size(40.dp), tint = TextSecondary)
                        }
                        Spacer(Modifier.height(16.dp))
                        Text("No measurements yet", color = TextSecondary, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(4.dp))
                        Text("Go take some readings!", color = TextDisabled, style = MaterialTheme.typography.bodySmall)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(measurements, key = { it.measurementId }) { entity ->
                        MeasurementCard(entity = entity, onDelete = { viewModel.delete(entity.measurementId) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SiviFilterChip(selected: Boolean, label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(MaterialTheme.shapes.extraLarge)
            .background(
                if (selected) Brush.linearGradient(listOf(ForestTeal, GradientEnd))
                else Brush.linearGradient(listOf(BgSurface, BgSurface))
            )
            .border(
                1.dp,
                if (selected) Color.Transparent else OutlineBright,
                MaterialTheme.shapes.extraLarge
            )
    ) {
        FilterChip(
            selected = selected,
            onClick  = onClick,
            label    = { Text(label, color = if (selected) BgDeep else TextSecondary) },
            colors   = FilterChipDefaults.filterChipColors(
                containerColor         = Color.Transparent,
                selectedContainerColor = Color.Transparent
            ),
            border = null
        )
    }
}

@Composable
private fun MeasurementCard(entity: MeasurementEntity, onDelete: () -> Unit) {
    val dateFormat = remember { SimpleDateFormat("dd MMM yyyy  HH:mm", Locale.getDefault()) }
    val date       = dateFormat.format(Date(entity.timestampMs))

    val (modeIcon, modeGradient) = when (entity.mode) {
        MeasurementMode.DBH    -> Icons.Default.Circle   to listOf(ForestTeal, Color(0xFF00A886))
        MeasurementMode.HEIGHT -> Icons.Default.Height   to listOf(SensorBlue, Color(0xFF7B61FF))
        MeasurementMode.CROWN  -> Icons.Default.OpenWith to listOf(SensorAmber, Color(0xFFFF8A00))
    }
    val valueText = when (entity.mode) {
        MeasurementMode.DBH    -> String.format("%.1f cm  DBH",    entity.derivedValueCm)
        MeasurementMode.HEIGHT -> String.format("%.1f m  height",  entity.derivedValueCm / 100f)
        MeasurementMode.CROWN  -> String.format("%.1f m  crown",   entity.derivedValueCm / 100f)
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.large)
            .background(BgSurface)
            .border(1.dp, OutlineSoft, MaterialTheme.shapes.large)
    ) {
        Row(
            modifier = Modifier.padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Mode icon badge with gradient
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(Brush.linearGradient(modeGradient)),
                contentAlignment = Alignment.Center
            ) {
                Icon(modeIcon, null, tint = BgDeep, modifier = Modifier.size(24.dp))
            }

            Spacer(Modifier.width(14.dp))

            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(valueText, style = MaterialTheme.typography.titleMedium, color = TextPrimary)
                    if (entity.accepted) {
                        Spacer(Modifier.width(8.dp))
                        Icon(Icons.Default.CheckCircle, null, Modifier.size(16.dp), tint = SensorGreen)
                    }
                }
                Spacer(Modifier.height(2.dp))
                Text(date, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                Text("Pod: ${entity.deviceSerial}", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                if (entity.mode == MeasurementMode.DBH && entity.confidencePercent > 0) {
                    Spacer(Modifier.height(2.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .height(4.dp)
                                .width((entity.confidencePercent * 0.8f).dp)
                                .clip(MaterialTheme.shapes.extraSmall)
                                .background(
                                    Brush.linearGradient(
                                        when {
                                            entity.confidencePercent >= 80 -> listOf(SensorGreen,  SensorGreen)
                                            entity.confidencePercent >= 55 -> listOf(SensorAmber,  SensorAmber)
                                            else                           -> listOf(SensorRed,    SensorRed)
                                        }
                                    )
                                )
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("${entity.confidencePercent}%", style = MaterialTheme.typography.labelSmall, color = TextSecondary)
                    }
                }
            }

            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, null, tint = SensorRed.copy(alpha = 0.7f), modifier = Modifier.size(20.dp))
            }
        }
    }
}
