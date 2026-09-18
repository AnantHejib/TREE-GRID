package com.treesurvey.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.ui.components.*
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.DbhViewModel
import java.io.File
import java.util.Locale

@Composable
fun DbhResultScreen(
    viewModel: DbhViewModel,
    onAccept: () -> Unit,
    onRetake: () -> Unit
) {
    val result by viewModel.result.collectAsState()
    val saving by viewModel.isSaving.collectAsState()
    val entity by viewModel.measurement.collectAsState()
    val error by viewModel.errorMessage.collectAsState()
    var exporting by remember { mutableStateOf(false) }
    var showRawMask by remember { mutableStateOf(false) }
    val busy = saving || exporting
    val dbh = result as? MeasurementResult.Dbh

    BackHandler {
        if (!busy) {
            viewModel.retake()
            onRetake()
        }
    }

    SurveyScaffold(
        title = "Trunk Measurement",
        subtitle = "Review DBH Result",
        onBack = {
            if (!busy) {
                viewModel.retake()
                onRetake()
            }
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (dbh != null) {
                // ── Mask / Overlay Toggle ────────────────────────────
                if (dbh.rawMaskJpegPath != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (!showRawMask) Color(0x3500FF88) else Color(0x18FFFFFF))
                                .border(
                                    1.dp,
                                    if (!showRawMask) NeonGreen else Color(0x30FFFFFF),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { showRawMask = false }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "Annotated Overlay",
                                fontSize = 13.sp,
                                fontWeight = if (!showRawMask) FontWeight.Bold else FontWeight.Normal,
                                color = if (!showRawMask) NeonGreen else TextSecondary
                            )
                        }

                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (showRawMask) Color(0x3500E5FF) else Color(0x18FFFFFF))
                                .border(
                                    1.dp,
                                    if (showRawMask) NeonCyan else Color(0x30FFFFFF),
                                    RoundedCornerShape(12.dp)
                                )
                                .clickable { showRawMask = true }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                "Raw Trunk Mask",
                                fontSize = 13.sp,
                                fontWeight = if (showRawMask) FontWeight.Bold else FontWeight.Normal,
                                color = if (showRawMask) NeonCyan else TextSecondary
                            )
                        }
                    }
                }

                // ── Image Card with Glass Border ─────────────────────
                val displayPath = if (showRawMask && dbh.rawMaskJpegPath != null) {
                    dbh.rawMaskJpegPath
                } else {
                    dbh.processedJpegPath
                }

                GlassCard(
                    modifier = Modifier.fillMaxWidth(),
                    borderColor = Color(0x50FFFFFF),
                    backgroundColor = Color(0x350C1D17)
                ) {
                    AsyncImage(
                        model = File(displayPath),
                        contentDescription = if (showRawMask) "Raw segmentation trunk mask" else "Detected trunk area and DBH measurement line",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(260.dp)
                            .padding(6.dp)
                            .clip(RoundedCornerShape(14.dp))
                    )
                }

                // ── Hero DBH Measurement Glass Card ──────────────────
                GlassHeroCard(
                    title = "DETECTED TRUNK DIAMETER",
                    accentColor = NeonGreen
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Row(verticalAlignment = Alignment.Bottom) {
                            Text(
                                text = "%.1f".format(Locale.US, dbh.dbhCm),
                                fontSize = 48.sp,
                                fontWeight = FontWeight.Black,
                                fontFamily = FontFamily.Monospace,
                                color = NeonGreen
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "cm DBH",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary,
                                modifier = Modifier.padding(bottom = 8.dp)
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            GlassBadge(
                                text = "RANGE: %.2f m".format(Locale.US, dbh.rangeM),
                                color = NeonCyan
                            )
                            GlassBadge(
                                text = "CONFIDENCE: %d%%".format(Locale.US, dbh.confidencePercent),
                                color = if (dbh.confidencePercent >= 70) NeonGreen else NeonAmber
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "Measurement uncertainty: ± %.1f cm".format(Locale.US, dbh.uncertaintyCm),
                            fontSize = 12.sp,
                            color = TextSecondary
                        )
                    }
                }

                // ── Detailed Telemetry Metrics Grid ──────────────────
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassCard(modifier = Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("IMU PITCH", fontSize = 10.sp, color = TextSecondary)
                            Text(
                                "%+.1f°".format(Locale.US, dbh.pitchDeg),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                    }
                    GlassCard(modifier = Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("IMU ROLL", fontSize = 10.sp, color = TextSecondary)
                            Text(
                                "%+.1f°".format(Locale.US, dbh.rollDeg),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                    }
                    GlassCard(modifier = Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("UNCERTAINTY", fontSize = 10.sp, color = TextSecondary)
                            Text(
                                "±%.1f cm".format(Locale.US, dbh.uncertaintyCm),
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                color = NeonCyan
                            )
                        }
                    }
                }

                // ── Metrology Diagnostics: Uncertainty & Band Verification ──
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    GlassCard(modifier = Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("BAND COVERAGE", fontSize = 9.sp, color = TextSecondary)
                            Text(
                                "%.0f%%".format(Locale.US, dbh.bandRowCoveragePercent),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = if (dbh.bandRowCoveragePercent >= 60f) NeonGreen else NeonAmber
                            )
                        }
                    }
                    GlassCard(modifier = Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("WIDTH SPREAD", fontSize = 9.sp, color = TextSecondary)
                            Text(
                                "%.1f px".format(Locale.US, dbh.widthSpreadPx),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                    }
                    GlassCard(modifier = Modifier.weight(1f)) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text("RANGE 1σ", fontSize = 9.sp, color = TextSecondary)
                            Text(
                                "±%.2f m".format(Locale.US, dbh.calibratedRangeUncertaintyM),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = TextPrimary
                            )
                        }
                    }
                }

                // ── Warnings (if any) ────────────────────────────────
                val warnings = buildList {
                    if (dbh.qualityFlags and 0x01 != 0) add("Trunk edge is clipped")
                    if (dbh.qualityFlags and 0x02 != 0) add("Low edge confidence")
                    if (dbh.qualityFlags and 0x04 != 0) add("Multiple trunks detected")
                    if (dbh.qualityFlags and 0x08 != 0) add("Camera optics are estimated")
                    if (dbh.qualityFlags and 0x10 != 0) add("Classical detection used; trained model unavailable")
                    if (dbh.qualityFlags and 0x20 != 0) add("High uncertainty; verify range and calibration")
                }
                if (warnings.isNotEmpty()) {
                    GlassCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = NeonAmber.copy(alpha = 0.6f),
                        backgroundColor = Color(0x3033220A)
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                "Quality Notice",
                                fontWeight = FontWeight.Bold,
                                color = NeonAmber,
                                fontSize = 12.sp
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                warnings.joinToString(". "),
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                    }
                }
            }

            // ── Saved Instantly Glass Status ─────────────────────────
            GlassCard(
                modifier = Modifier.fillMaxWidth(),
                borderColor = NeonGreen.copy(alpha = 0.5f),
                backgroundColor = Color(0x350A241A)
            ) {
                Row(
                    modifier = Modifier.padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(36.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color(0x3000FF88)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            tint = NeonGreen,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                    Column {
                        Text(
                            "Measurement Saved Instantly",
                            fontWeight = FontWeight.Bold,
                            color = NeonGreen,
                            fontSize = 14.sp
                        )
                        val lat = entity?.latitude
                        val lon = entity?.longitude
                        if (lat != null && lon != null) {
                            Text(
                                "📍 GPS: %.5f°, %.5f° (±%.1fm)".format(
                                    Locale.US,
                                    lat,
                                    lon,
                                    entity?.locationAccuracyM ?: 5f
                                ),
                                fontSize = 12.sp,
                                color = TextPrimary
                            )
                        } else {
                            Text(
                                "Saved to local device survey records",
                                fontSize = 12.sp,
                                color = TextSecondary
                            )
                        }
                    }
                }
            }

            GlassDivider()

            // ── Survey Evidence Actions & Coordinates ────────────────
            entity?.let { record ->
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            "Photo & Export",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = TextPrimary
                        )
                        SurveyEvidenceActions(
                            entity = record,
                            enabled = !busy,
                            onBusyChanged = { exporting = it }
                        )
                        TreeCoordinateEditor(
                            entity = record,
                            enabled = !busy,
                            onSave = viewModel::setTreeCoordinates
                        )
                    }
                }
            }

            error?.let {
                Text(it, color = SensorRed, fontSize = 12.sp)
            }

            // ── Glass Action Buttons ─────────────────────────────────
            GlassButton(
                text = "Done / Next Tree",
                onClick = {
                    viewModel.retake()
                    onAccept()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy && dbh != null,
                accentColor = NeonGreen
            )

            GlassButton(
                text = "Retake Measurement",
                onClick = {
                    viewModel.retake()
                    onRetake()
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !busy,
                accentColor = NeonCyan
            )
        }
    }
}
