package io.pm.finlight.ui.navigation

import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import io.pm.finlight.di.FinlightViewModelFactory
import io.pm.finlight.ui.screens.AnnualSimulatorScreen
import io.pm.finlight.ui.screens.WhatIfSimulatorScreen
import io.pm.finlight.ui.viewmodel.AnnualSimulatorViewModel
import io.pm.finlight.ui.viewmodel.WhatIfViewModel

fun NavGraphBuilder.simulatorsNavGraph(navController: NavController) {
    composable(
        route = "what_if_simulator",
        enterTransition = standardEnterTransition,
        exitTransition = standardExitTransition,
        popEnterTransition = standardPopEnterTransition,
        popExitTransition = standardPopExitTransition,
    ) {
        val context = LocalContext.current
        val whatIfViewModel: WhatIfViewModel = viewModel(factory = FinlightViewModelFactory.create(context))
        WhatIfSimulatorScreen(navController, whatIfViewModel)
    }

    composable(
        route = "annual_simulator",
        enterTransition = standardEnterTransition,
        exitTransition = standardExitTransition,
        popEnterTransition = standardPopEnterTransition,
        popExitTransition = standardPopExitTransition,
    ) {
        val context = LocalContext.current
        val annualSimulatorViewModel: AnnualSimulatorViewModel = viewModel(factory = FinlightViewModelFactory.create(context))
        AnnualSimulatorScreen(navController, annualSimulatorViewModel)
    }
}
