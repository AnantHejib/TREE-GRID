package com.treesurvey.app.ui.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect

@Composable
fun StartupSplashScreen(onEnterApp: () -> Unit) {
    LaunchedEffect(Unit) { onEnterApp() }
}
