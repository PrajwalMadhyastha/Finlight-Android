package io.pm.finlight.ui.navigation

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.navigation.NavController
import androidx.navigation.NavDeepLinkRequest
import androidx.navigation.NavDestination
import androidx.navigation.NavGraph
import androidx.navigation.compose.ComposeNavigator
import androidx.navigation.compose.composable
import androidx.navigation.createGraph
import io.pm.finlight.PotentialTransaction

const val APPROVE_ROUTE = "approve_transaction_screen?potentialTxnJson={potentialTxnJson}"
const val APPROVE_ARG = "potentialTxnJson"
const val APPROVE_DEEP_LINK = "app://finlight.pm.io/approve_transaction_screen?potentialTxnJson="
const val LINK_RECURRING_ROUTE = "link_recurring_transaction/{potentialTransactionJson}"
const val LINK_RECURRING_DEEP_LINK = "app://finlight.pm.io/link_recurring/"
const val POTENTIAL_TRANSACTION_ARG = "potentialTransactionJson"

const val PERCENT_PLUS_MERCHANT = "A+B 5% Store"
const val PERCENT_PLUS_MESSAGE = "Get 5% cashback a+b 100%"

/** A valid payload whose merchant and SMS body carry `%`, `100%`, `+` and spaces, which a second decode corrupts. */
fun percentAndPlusPotentialTransaction(): PotentialTransaction =
    PotentialTransaction(
        sourceSmsId = 789L,
        smsSender = "TravelSender",
        amount = 50.0,
        transactionType = "expense",
        merchantName = PERCENT_PLUS_MERCHANT,
        originalMessage = PERCENT_PLUS_MESSAGE,
        date = 1_797_968_285_254L,
    )

/** Builds the full app navigation graph on a plain [NavController], as the production NavHost does. */
fun buildFinlightTestNavGraph(context: Context): Pair<NavController, NavGraph> {
    val navController = NavController(context)
    navController.navigatorProvider.addNavigator(ComposeNavigator())
    val navGraph =
        navController.createGraph(startDestination = "splash_screen") {
            composable("splash_screen") {}
            dashboardNavGraph(navController)
            transactionsNavGraph(navController)
            reportsNavGraph(navController)
            settingsNavGraph(navController)
            budgetsNavGraph(navController)
            accountsNavGraph(navController)
            goalsNavGraph(navController)
            rulesNavGraph(navController)
            simulatorsNavGraph(navController)
        }
    return navController to navGraph
}

/** Resolves [uri] against [destination]'s deep links (the external / notification path) and returns the matched args. */
@SuppressLint("RestrictedApi")
fun NavDestination.matchDeepLinkArgs(uri: String): Bundle? =
    matchDeepLink(NavDeepLinkRequest.Builder.fromUri(Uri.parse(uri)).build())?.matchingArgs

/** Resolves an internal `navigate(route)` string against [destination] and returns the matched args. */
@SuppressLint("RestrictedApi")
fun NavDestination.matchRouteArgs(route: String): Bundle? = matchDeepLink(route)?.matchingArgs

/** Runs Navigation's argument verification (as `NavController.handleDeepLink` does) on [args]. */
@SuppressLint("RestrictedApi")
fun NavDestination.verifyArgs(args: Bundle?): Bundle? = addInDefaultArgs(args)
