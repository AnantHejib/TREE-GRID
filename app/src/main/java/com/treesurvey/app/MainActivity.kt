package com.treesurvey.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.navigation.compose.rememberNavController
import com.treesurvey.app.ui.navigation.AppNavGraph
import com.treesurvey.app.ui.theme.ThemeState
import com.treesurvey.app.ui.theme.AppSettings
import com.treesurvey.app.ui.theme.TreeSurveyTheme
import com.treesurvey.app.network.CloudSyncManager

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AppSettings.initialize(applicationContext)
        CloudSyncManager.initialize(applicationContext)
        enableEdgeToEdge()
        setContent {
            TreeSurveyTheme(darkTheme = ThemeState.isDarkMode) {
                val navController = rememberNavController()
                AppNavGraph(navController = navController)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        CloudSyncManager.requestSync()
    }
}
