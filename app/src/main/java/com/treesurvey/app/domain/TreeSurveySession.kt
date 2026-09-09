package com.treesurvey.app.domain

import com.treesurvey.app.data.db.MeasurementEntity
import com.treesurvey.app.domain.model.MeasurementMode
import java.util.UUID

/** Links DBH, height and crown measurements to one physical tree. */
object TreeSurveySession {
    var activeTreeId: String? = null
        private set

    fun startNewTree(): String = UUID.randomUUID().toString().also { activeTreeId = it }

    fun use(treeId: String) { activeTreeId = treeId }

    fun useLatestTree(records: List<MeasurementEntity>): String = records
        .firstOrNull { it.accepted && it.mode == MeasurementMode.DBH }
        ?.sessionId
        ?.also(::use)
        ?: startNewTree()

    fun currentOrNew(): String = activeTreeId ?: startNewTree()
}
