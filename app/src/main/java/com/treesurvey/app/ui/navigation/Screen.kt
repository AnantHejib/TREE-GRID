package com.treesurvey.app.ui.navigation

/**
 * All navigation destinations in the app (Kinetics TreeGrid V2).
 */
sealed class Screen(val route: String) {
    data object Startup : Screen("startup")
    data object Connect : Screen("connect")
    data object DeviceCheck : Screen("device_check")
    data object Home : Screen("home")
    data object Dbh : Screen("dbh")
    data object DbhResult : Screen("dbh_result")
    data object Height : Screen("height")
    data object Crown : Screen("crown")
    data object History : Screen("history")
    data object SurveyMap : Screen("survey_map")
    data object ArTreeTrack : Screen("ar_tree_track")
    data object Calibration : Screen("calibration")
    data object ProfileSettings : Screen("profile_settings")
    data object TreeMeasurement : Screen("tree_measurement")
}
