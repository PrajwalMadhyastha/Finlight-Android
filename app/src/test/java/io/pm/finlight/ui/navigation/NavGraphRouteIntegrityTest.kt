package io.pm.finlight.ui.navigation

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.navigation.NavController
import androidx.navigation.NavGraph
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.gson.Gson
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.BottomNavItem
import io.pm.finlight.utils.PotentialTransactionNavArg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@SuppressLint("RestrictedApi")
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class NavGraphRouteIntegrityTest {
    private lateinit var context: Context
    private lateinit var navController: NavController
    private lateinit var navGraph: NavGraph

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        val (controller, graph) = buildFinlightTestNavGraph(context)
        navController = controller
        navGraph = graph
    }

    @Test
    fun testAll52RoutesAreRegistered() {
        val routes = mutableSetOf<String>()
        navGraph.forEach { destination ->
            destination.route?.let { routes.add(it) }
        }

        val expectedRoutes =
            setOf(
                "splash_screen",
                "customize_dashboard",
                BottomNavItem.Dashboard.route,
                "transaction_list?initialTab={initialTab}",
                "search_screen?categoryId={categoryId}&date={date}&safeToSpend={safeToSpend}&focusSearch={focusSearch}&expandFilters={expandFilters}&query={query}",
                "income_screen",
                "approve_transaction_screen?potentialTxnJson={potentialTxnJson}",
                "add_transaction?isCsvEdit={isCsvEdit}&csvLineNumber={csvLineNumber}&initialDataJson={initialDataJson}&transactionType={transactionType}",
                "transaction_detail/{transactionId}",
                "split_transaction/{transactionId}",
                "link_transaction_screen/{potentialTransactionJson}",
                "link_recurring_transaction/{potentialTransactionJson}",
                "recurring_transactions",
                "add_recurring_transaction?ruleId={ruleId}&patternSignature={patternSignature}",
                "confirm_pending_transaction/{transactionId}/{ruleId}",
                BottomNavItem.Reports.route,
                "analysis_screen",
                "batch_analysis",
                "analysis_detail_screen/{dimension}/{dimensionId}/{startDate}/{endDate}?title={title}",
                "time_period_report_screen/{timePeriod}?date={date}&showPreviousMonth={showPreviousMonth}",
                "category_detail/{categoryName}/{month}/{year}",
                "merchant_detail/{merchantName}/{month}/{year}",
                BottomNavItem.Profile.route,
                "edit_profile",
                "appearance_settings",
                "automation_settings",
                "notification_settings",
                "data_settings",
                "currency_travel_settings?tripId={tripId}",
                "trip_detail/{tripId}/{tagId}",
                "csv_validation_screen",
                "review_sms_screen",
                "sms_debug_screen",
                "budget_screen",
                "annual_budget_planning",
                "add_budget",
                "edit_budget/{budgetId}",
                "category_list",
                "account_list?reorder={reorder}",
                "add_account",
                "edit_account/{accountId}",
                "account_detail/{accountId}",
                "goal_screen",
                "add_edit_goal/{goalId}",
                "goal_detail/{goalId}",
                "manage_parse_rules",
                "manage_ignore_rules",
                "manage_merchant_rules",
                "tag_management",
                "rule_creation_screen?potentialTransactionJson={potentialTransactionJson}&ruleId={ruleId}",
                "what_if_simulator",
                "annual_simulator",
            )

        assertEquals("Total registered routes must match exactly 52", 52, routes.size)
        expectedRoutes.forEach { expectedRoute ->
            assertTrue("Route $expectedRoute must be registered", routes.contains(expectedRoute))
        }
    }

    @Test
    fun testDeepLinksIntegrity() {
        val reportsDest = navGraph.findNode(BottomNavItem.Reports.route)
        assertNotNull(reportsDest)
        assertTrue(reportsDest!!.hasDeepLink(Uri.parse("app://finlight.pm.io/reports")))

        val reviewSmsDest = navGraph.findNode("review_sms_screen")
        assertNotNull(reviewSmsDest)
        assertTrue(reviewSmsDest!!.hasDeepLink(Uri.parse("app://finlight.pm.io/review_sms")))

        val txnDetailDest = navGraph.findNode("transaction_detail/{transactionId}")
        assertNotNull(txnDetailDest)
        assertTrue(txnDetailDest!!.hasDeepLink(Uri.parse("app://finlight.pm.io/transaction_detail/123")))

        val confirmPendingDest = navGraph.findNode("confirm_pending_transaction/{transactionId}/{ruleId}")
        assertNotNull(confirmPendingDest)
        assertTrue(confirmPendingDest!!.hasDeepLink(Uri.parse("app://finlight.pm.io/confirm_pending_transaction/1/2")))
        assertTrue(confirmPendingDest.hasDeepLink(Uri.parse("app://finlight.pm.io/confirm_pending/1/2")))

        val timePeriodReportDest =
            navGraph.findNode("time_period_report_screen/{timePeriod}?date={date}&showPreviousMonth={showPreviousMonth}")
        assertNotNull(timePeriodReportDest)
        assertTrue(timePeriodReportDest!!.hasDeepLink(Uri.parse("app://finlight.pm.io/report/MONTHLY?date=123456789&showPreviousMonth=true")))

        val approveTxnDest = navGraph.findNode("approve_transaction_screen?potentialTxnJson={potentialTxnJson}")
        assertNotNull(approveTxnDest)
        assertTrue(approveTxnDest!!.hasDeepLink(Uri.parse("app://finlight.pm.io/approve_transaction_screen?potentialTxnJson=testJson")))

        val linkRecurringDest = navGraph.findNode("link_recurring_transaction/{potentialTransactionJson}")
        assertNotNull(linkRecurringDest)
        assertTrue(linkRecurringDest!!.hasDeepLink(Uri.parse("app://finlight.pm.io/link_recurring/testJson")))
    }

    @Test
    fun testAccountListRouteResolvesDefaultAndExplicitReorderArgs() {
        val accountListDest = navGraph.findNode("account_list?reorder={reorder}")
        assertNotNull(accountListDest)

        val defaultMatch = accountListDest!!.matchDeepLink("account_list")
        assertNotNull(defaultMatch)
        assertEquals(false, defaultMatch!!.matchingArgs?.getBoolean("reorder"))

        val explicitTrueMatch = accountListDest.matchDeepLink("account_list?reorder=true")
        assertNotNull(explicitTrueMatch)
        assertEquals(true, explicitTrueMatch!!.matchingArgs?.getBoolean("reorder"))
    }

    @Test
    fun testNullJsonDeepLinkArgumentsPassNavigationArgumentVerification() {
        val approveDest = navGraph.findNode(APPROVE_ROUTE)!!
        val linkRecurringDest = navGraph.findNode(LINK_RECURRING_ROUTE)!!
        val acceptedLinks =
            listOf(
                Triple(approveDest, "${APPROVE_DEEP_LINK}null", APPROVE_ARG),
                Triple(approveDest, "app://finlight.pm.io/approve_transaction_screen", APPROVE_ARG),
                Triple(approveDest, "${APPROVE_DEEP_LINK}%7BpotentialTxnJson%7D", APPROVE_ARG),
                Triple(linkRecurringDest, "${LINK_RECURRING_DEEP_LINK}null", POTENTIAL_TRANSACTION_ARG),
            )
        acceptedLinks.forEach { (dest, uri, argName) ->
            val matchingArgs = dest.matchDeepLinkArgs(uri)
            assertNotNull("$uri must match its deep link", matchingArgs)
            val verified = dest.verifyArgs(matchingArgs)
            assertNull("$uri must resolve to a null argument", verified?.getString(argName))
        }
        assertNull(linkRecurringDest.matchDeepLinkArgs(LINK_RECURRING_DEEP_LINK))
    }

    @Test
    fun testJsonNavArgumentsAreDecodedExactlyOnce() {
        val txn = percentAndPlusPotentialTransaction()
        val txnJson = Gson().toJson(txn)
        val encodedTxn = PotentialTransactionNavArg.encode(txn)
        val csvJson = Gson().toJson(mapOf("Amount" to "5%", "Notes" to "a+b c/d"))
        val routeCases =
            listOf(
                Triple(APPROVE_ROUTE, "approve_transaction_screen?potentialTxnJson=$encodedTxn", APPROVE_ARG) to txnJson,
                Triple(
                    "link_transaction_screen/{potentialTransactionJson}",
                    "link_transaction_screen/$encodedTxn",
                    POTENTIAL_TRANSACTION_ARG,
                ) to txnJson,
                Triple(
                    "rule_creation_screen?potentialTransactionJson={potentialTransactionJson}&ruleId={ruleId}",
                    "rule_creation_screen?potentialTransactionJson=$encodedTxn",
                    POTENTIAL_TRANSACTION_ARG,
                ) to txnJson,
                Triple(
                    "add_transaction?isCsvEdit={isCsvEdit}&csvLineNumber={csvLineNumber}&initialDataJson={initialDataJson}&transactionType={transactionType}",
                    "add_transaction?isCsvEdit=true&csvLineNumber=2&initialDataJson=${Uri.encode(csvJson)}",
                    "initialDataJson",
                ) to csvJson,
            )
        routeCases.forEach { (route, expectedJson) ->
            val (pattern, sentRoute, argName) = route
            val matchingArgs = navGraph.findNode(pattern)!!.matchRouteArgs(sentRoute)
            assertEquals("$pattern must receive the sender's JSON unchanged", expectedJson, matchingArgs?.getString(argName))
        }

        val linkRecurringArgs = navGraph.findNode(LINK_RECURRING_ROUTE)!!.matchDeepLinkArgs("$LINK_RECURRING_DEEP_LINK$encodedTxn")
        assertEquals(txnJson, linkRecurringArgs?.getString(POTENTIAL_TRANSACTION_ARG))
    }
}
