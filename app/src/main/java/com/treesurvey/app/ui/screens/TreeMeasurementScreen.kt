package com.treesurvey.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Height
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.domain.model.MeasurementMode
import java.util.Locale

@Composable
fun TreeMeasurementScreen(
    records: List<MeasurementEntity>,
    treeId: String,
    onHeight: () -> Unit,
    onCrown: () -> Unit,
    onBack: () -> Unit
) {
    val treeRecords = records.filter { it.sessionId == treeId && it.accepted }
    val dbh = treeRecords.firstOrNull { it.mode == MeasurementMode.DBH }
    val height = treeRecords.firstOrNull { it.mode == MeasurementMode.HEIGHT }
    val crown = treeRecords.firstOrNull { it.mode == MeasurementMode.CROWN }

    SurveyScaffold("Tree measurement", "Tree ID ${treeId.take(8).uppercase()}", onBack = onBack) { padding ->
        Column(Modifier.padding(padding).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(if (dbh == null) "DBH required first" else "Tree location and DBH linked",
                        style = MaterialTheme.typography.titleLarge)
                    Text(if (dbh == null) "Return and calculate DBH to establish this tree record and geotag."
                        else "DBH %.1f cm - %s".format(Locale.US, dbh.derivedValueCm, locationLabel(dbh)),
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text("Add measurements", style = MaterialTheme.typography.titleLarge)
            Card(Modifier.fillMaxWidth()) {
                SurveyToolRow("Tree height", height?.let { "Saved - %.1f m".format(Locale.US, it.derivedValueCm / 100f) }
                    ?: "Measure base and top angles", Icons.Default.Height, onHeight, enabled = dbh != null)
                HorizontalDivider(Modifier.padding(horizontal = 16.dp))
                SurveyToolRow("Crown width", crown?.let { "Saved - %.1f m".format(Locale.US, it.derivedValueCm / 100f) }
                    ?: "Measure left and right canopy edges", Icons.Default.OpenWith, onCrown, enabled = dbh != null)
            }
            Text("DBH, height, crown width, and location share this tree ID. The map shows one dot for this tree.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
