package com.treesurvey.app.ui.navigation

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import com.treesurvey.app.domain.CalibrationRepository
import com.treesurvey.app.domain.MeasurementCoordinator
import com.treesurvey.app.network.ConnectionManager
import com.treesurvey.app.data.repository.LocalRepository
import com.treesurvey.app.ui.screens.*
import com.treesurvey.app.ui.viewmodels.*

@Composable
fun AppNavGraph(navController: NavHostController) {
    val context = LocalContext.current
    fun openTab(route: String) {
        navController.navigate(route) {
            popUpTo(Screen.Home.route) { inclusive = false }
            launchSingleTop = true
        }
    }

    NavHost(navController = navController, startDestination = Screen.Startup.route) {

        composable(Screen.Startup.route) {
            StartupSplashScreen(
                onConnectPod = { navController.navigate(Screen.Connect.route) },
                onContinueWithPhone = {
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.Startup.route) { inclusive = true }
                    }
                }
            )
        }

        composable(Screen.Connect.route) {
            val vm: ConnectViewModel = viewModel(
                factory = ConnectViewModel.factory(context)
            )
            ConnectScreen(
                viewModel = vm,
                onConnected = { navController.navigate(Screen.DeviceCheck.route) },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.DeviceCheck.route) {
            val vm: DeviceCheckViewModel = viewModel(
                factory = DeviceCheckViewModel.factory(context)
            )
            DeviceCheckScreen(
                viewModel = vm,
                onReady = {
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.DeviceCheck.route) { inclusive = true }
                    }
                },
                onFailed = {
                    navController.popBackStack()
                }
            )
        }

        composable(Screen.Home.route) {
            val vm: HomeViewModel = viewModel(
                factory = HomeViewModel.factory(context)
            )
            HomeScreen(
                viewModel = vm,
                onNavigateDbh = {
                    com.treesurvey.app.domain.TreeSurveySession.startNewTree()
                    navController.navigate(Screen.Dbh.route)
                },
                onNavigateHeight = { navController.navigate(Screen.Height.route) },
                onNavigateCrown = { navController.navigate(Screen.Crown.route) },
                onNavigateHistory = { openTab(Screen.History.route) },
                onNavigateMap = { openTab(Screen.SurveyMap.route) },
                onNavigateProfile = { navController.navigate(Screen.ProfileSettings.route) },
                onNavigateTreeMeasurement = {
                    com.treesurvey.app.domain.TreeSurveySession.useLatestTree(vm.records.value)
                    navController.navigate(Screen.TreeMeasurement.route)
                },
                onNavigateArTrack = { navController.navigate(Screen.ArTreeTrack.route) },
                onNavigateCalibration = { navController.navigate(Screen.Calibration.route) },
                onDisconnect = {
                    navController.navigate(Screen.Connect.route)
                }
            )
        }

        composable(Screen.ArTreeTrack.route) {
            val vm: ArTreeViewModel = viewModel(
                factory = ArTreeViewModel.factory(context)
            )
            ArTreeTrackingScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.Calibration.route) {
            val vm: CalibrationViewModel = viewModel(
                factory = CalibrationViewModel.factory(context)
            )
            CalibrationScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.Dbh.route) {
            val vm: DbhViewModel = viewModel(
                factory = DbhViewModel.factory(context)
            )
            DbhScreen(
                viewModel = vm,
                onResultReady = { navController.navigate(Screen.DbhResult.route) },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.DbhResult.route) { entry ->
            val captureEntry = remember(entry) { navController.getBackStackEntry(Screen.Dbh.route) }
            val vm: DbhViewModel = viewModel(
                viewModelStoreOwner = captureEntry,
                factory = DbhViewModel.factory(context)
            )
            DbhResultScreen(
                viewModel = vm,
                onAccept = {
                    navController.navigate(Screen.TreeMeasurement.route) { popUpTo(Screen.Home.route) { inclusive = false } }
                },
                onRetake = { navController.popBackStack() }
            )
        }

        composable(Screen.Height.route) {
            val vm: HeightViewModel = viewModel(
                factory = HeightViewModel.factory(context)
            )
            HeightScreen(
                viewModel = vm,
                onAccept = {
                    navController.navigate(Screen.TreeMeasurement.route) {
                        popUpTo(Screen.TreeMeasurement.route) { inclusive = true }
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.Crown.route) {
            val vm: CrownViewModel = viewModel(
                factory = CrownViewModel.factory(context)
            )
            CrownScreen(
                viewModel = vm,
                onAccept = {
                    navController.navigate(Screen.TreeMeasurement.route) {
                        popUpTo(Screen.TreeMeasurement.route) { inclusive = true }
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.SurveyMap.route) {
            val vm: SurveyMapViewModel = viewModel(factory = SurveyMapViewModel.factory(context))
            SurveyMapScreen(vm, onBack = { openTab(Screen.Home.route) }, onRecords = { openTab(Screen.History.route) })
        }

        composable(Screen.History.route) {
            val vm: HistoryViewModel = viewModel(
                factory = HistoryViewModel.factory(context)
            )
            HistoryScreen(
                viewModel = vm,
                onBack = { openTab(Screen.Home.route) },
                onMap = { openTab(Screen.SurveyMap.route) }
            )
        }

        composable(Screen.TreeMeasurement.route) {
            val vm: HomeViewModel = viewModel(factory = HomeViewModel.factory(context))
            val records by vm.records.collectAsState()
            val treeId = com.treesurvey.app.domain.TreeSurveySession.currentOrNew()
            TreeMeasurementScreen(records, treeId,
                onHeight = { navController.navigate(Screen.Height.route) },
                onCrown = { navController.navigate(Screen.Crown.route) },
                onBack = { navController.popBackStack() })
        }

        composable(Screen.ProfileSettings.route) {
            ProfileSettingsScreen(onBack = { navController.popBackStack() },
                onManualCalibration = { navController.navigate(Screen.Calibration.route) })
        }
    }
}
