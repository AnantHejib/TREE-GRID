package com.treesurvey.app.domain.model

/**
 * The three measurement modes available in V1.
 */
enum class MeasurementMode(val displayName: String, val fullName: String) {
    DBH("DBH", "Diameter at Breast Height"),
    HEIGHT("Height", "Tree Height"),
    CROWN("Crown Width", "Crown Width")
}
