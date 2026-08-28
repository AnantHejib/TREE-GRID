package com.treesurvey.app.ui.screens

import androidx.compose.animation.core.*
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.treesurvey.app.domain.model.MeasurementResult
import com.treesurvey.app.ui.theme.*
import com.treesurvey.app.ui.viewmodels.DbhViewModel
import java.io.File

@Composable
fun DbhResultScreen(
    viewModel: DbhViewModel,
    onAccept: () -> Unit,
    onRetake: () -> Unit
) {
    val result    by viewModel.result.collectAsState()
    val dbhResult = result as? MeasurementResult.Dbh
    val context   = LocalContext.current
    val handshake = com.treesurvey.app.network.ConnectionManager.getInstance(context).handshake.collectAsState().value

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(BgDeep)
    ) {
        // Ambient glow behind result number
        Box(
            modifier = Modifier
                .size(240.dp)
                .align(Alignment.Center)
                .offset(y = 20.dp)
                .background(
                    Brush.radialGradient(listOf(ForestTeal.copy(alpha = 0.1f), Color.Transparent)),
                    CircleShape
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // Top bar
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 16.dp, bottom = 8.dp)
            ) {
                Text(
                    "DBH Result",
                    style = MaterialTheme.typography.headlineMedium,
                    color = TextPrimary,
                    modifier = Modifier.align(Alignment.Center)
                )
            }

            Spacer(Modifier.height(12.dp))

            // Evidence image card
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .clip(MaterialTheme.shapes.large)
                    .background(BgSurface)
                    .border(1.dp, OutlineSoft, MaterialTheme.shapes.large)
            ) {
                if (dbhResult != null && dbhResult.processedJpegPath.isNotEmpty()) {
                    AsyncImage(
                        model              = File(dbhResult.processedJpegPath),
                        contentDescription = "Evidence image",
                        contentScale       = ContentScale.Fit,
                        modifier           = Modifier.fillMaxSize()
                    )
                    // Edge overlay
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val scaleX = size.width / 2592f
                        val scaleY = size.height / 1944f
                        val leftX  = dbhResult.leftEdgePx  * scaleX
                        val rightX = dbhResult.rightEdgePx * scaleX
                        val rowY   = dbhResult.trunkRowPx  * scaleY
                        drawLine(SensorGreen, androidx.compose.ui.geometry.Offset(leftX,  rowY - 36f), androidx.compose.ui.geometry.Offset(leftX,  rowY + 36f), 4f)
                        drawLine(SensorGreen, androidx.compose.ui.geometry.Offset(rightX, rowY - 36f), androidx.compose.ui.geometry.Offset(rightX, rowY + 36f), 4f)
                        drawLine(SensorAmber, androidx.compose.ui.geometry.Offset(leftX,  rowY),      androidx.compose.ui.geometry.Offset(rightX, rowY),      3f)
                    }
                } else {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Icon(Icons.Default.Image, null, Modifier.size(48.dp), tint = TextSecondary)
                            Spacer(Modifier.height(8.dp))
                            Text("Evidence JPEG", color = TextSecondary, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }

            Spacer(Modifier.height(28.dp))

            // Big DBH number
            if (dbhResult != null) {
                Text(
                    String.format("%.1f", dbhResult.dbhCm),
                    style = MaterialTheme.typography.displayLarge,
                    color = ForestTeal
                )
                Text(
                    "cm  DBH",
                    style = MaterialTheme.typography.labelLarge,
                    color = TextSecondary,
                    letterSpacing = androidx.compose.ui.unit.TextUnit(2f, androidx.compose.ui.unit.TextUnitType.Sp)
                )

                Spacer(Modifier.height(24.dp))

                // Metadata row
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(MaterialTheme.shapes.large)
                        .background(BgSurface)
                        .border(1.dp, OutlineSoft, MaterialTheme.shapes.large)
                        .padding(vertical = 16.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly
                    ) {
                        ResultMetric("Range",    String.format("%.2f m", dbhResult.rangeM))
                        VerticalDivider()
                        ResultMetric("Confidence", "${dbhResult.confidencePercent}%",
                            valueColor = when {
                                dbhResult.confidencePercent >= 80 -> SensorGreen
                                dbhResult.confidencePercent >= 55 -> SensorAmber
                                else                              -> SensorRed
                            }
                        )
                        VerticalDivider()
                        ResultMetric("Px Width", "${dbhResult.rightEdgePx - dbhResult.leftEdgePx} px")
                    }
                }
            }

            Spacer(Modifier.weight(1f))

            // Accept / Retake
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                OutlinedButton(
                    onClick  = { viewModel.retake(); onRetake() },
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape    = MaterialTheme.shapes.large,
                    border   = androidx.compose.foundation.BorderStroke(1.5.dp, OutlineBright),
                    colors   = ButtonDefaults.outlinedButtonColors(contentColor = TextPrimary)
                ) {
                    Icon(Icons.Default.Refresh, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Retake", style = MaterialTheme.typography.labelLarge)
                }
                Button(
                    onClick  = {
                        viewModel.accept(
                            deviceSerial    = handshake?.deviceSerial    ?: "DEMO",
                            calibrationId   = handshake?.calibration?.calibrationId ?: "DEMO",
                            firmwareVersion = handshake?.firmwareVersion  ?: "0.0.0"
                        )
                        onAccept()
                    },
                    modifier = Modifier.weight(1f).height(56.dp),
                    shape    = MaterialTheme.shapes.large,
                    colors   = ButtonDefaults.buttonColors(containerColor = ForestTeal, contentColor = BgDeep)
                ) {
                    Icon(Icons.Default.Check, null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text("Accept", style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}

@Composable
private fun ResultMetric(
    label: String,
    value: String,
    valueColor: Color = TextPrimary
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = TextSecondary)
        Spacer(Modifier.height(4.dp))
        Text(value, style = MaterialTheme.typography.titleMedium, color = valueColor)
    }
}

@Composable
private fun VerticalDivider() {
    Box(
        modifier = Modifier
            .width(1.dp)
            .height(40.dp)
            .background(OutlineSoft)
    )
}
