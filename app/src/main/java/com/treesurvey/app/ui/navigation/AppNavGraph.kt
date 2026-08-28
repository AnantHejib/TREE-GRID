package com.treesurvey.app.ui.navigation

import android.content.Context
import androidx.compose.runtime.Composable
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

    NavHost(navController = navController, startDestination = Screen.Startup.route) {

        composable(Screen.Startup.route) {
            StartupSplashScreen(
                onEnterApp = {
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
                onConnected = { navController.navigate(Screen.DeviceCheck.route) }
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
                onNavigateDbh = { navController.navigate(Screen.Dbh.route) },
                onNavigateHeight = { navController.navigate(Screen.Height.route) },
                onNavigateCrown = { navController.navigate(Screen.Crown.route) },
                onNavigateHistory = { navController.navigate(Screen.History.route) },
                onNavigateArTrack = { navController.navigate(Screen.ArTreeTrack.route) },
                onNavigateCalibration = { navController.navigate(Screen.Calibration.route) },
                onDisconnect = {
                    navController.navigate(Screen.Connect.route) {
                        popUpTo(0) { inclusive = true }
                    }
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

        composable(Screen.DbhResult.route) {
            val vm: DbhViewModel = viewModel(
                factory = DbhViewModel.factory(context)
            )
            DbhResultScreen(
                viewModel = vm,
                onAccept = {
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.Home.route) { inclusive = false }
                    }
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
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.Home.route) { inclusive = false }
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
                    navController.navigate(Screen.Home.route) {
                        popUpTo(Screen.Home.route) { inclusive = false }
                    }
                },
                onBack = { navController.popBackStack() }
            )
        }

        composable(Screen.History.route) {
            val vm: HistoryViewModel = viewModel(
                factory = HistoryViewModel.factory(context)
            )
            HistoryScreen(
                viewModel = vm,
                onBack = { navController.popBackStack() }
            )
        }
    }
}
