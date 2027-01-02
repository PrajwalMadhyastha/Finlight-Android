package io.pm.finlight.ui.navigation

import android.os.Build
import android.os.Bundle
import androidx.navigation.NavGraph
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.navigation.ReportDrilldownRoutes.ANALYSIS_DETAIL_ROUTE
import io.pm.finlight.ui.navigation.ReportDrilldownRoutes.ARG_CATEGORY_NAME
import io.pm.finlight.ui.navigation.ReportDrilldownRoutes.ARG_MERCHANT_NAME
import io.pm.finlight.ui.navigation.ReportDrilldownRoutes.ARG_TITLE
import io.pm.finlight.ui.navigation.ReportDrilldownRoutes.CATEGORY_DETAIL_ROUTE
import io.pm.finlight.ui.navigation.ReportDrilldownRoutes.MERCHANT_DETAIL_ROUTE
import io.pm.finlight.ui.viewmodel.AnalysisDimension
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * Regression tests for #531: report drilldown names must survive encode -> Navigation's single decode -> read
 * byte-for-byte, with no second decode.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class ReportDrilldownRoutesTest {
    private lateinit var navGraph: NavGraph

    @Before
    fun setUp() {
        navGraph = buildFinlightTestNavGraph(ApplicationProvider.getApplicationContext()).second
    }

    /** Resolves [route] against the destination registered as [pattern] and asserts [argName] arrives as [expected]. */
    private fun assertRoundTrip(
        pattern: String,
        route: String,
        argName: String,
        expected: String,
    ): Bundle {
        val destination = checkNotNull(navGraph.findNode(pattern)) { "No destination registered for $pattern" }
        val args = destination.matchRouteArgs(route)
        assertNotNull("Route for <$expected> matched no destination", args)
        assertEquals(expected, ReportDrilldownRoutes.requireNameArg(args, argName))
        return args!!
    }

    private fun assertDrilldownRoundTrip(
        pattern: String,
        argName: String,
        buildRoute: (String, Int, Int) -> String,
    ) {
        TRICKY_NAMES.forEach { name ->
            val args = assertRoundTrip(pattern, buildRoute(name, 12, 2026), argName, name)
            assertEquals(12, args.getInt("month"))
            assertEquals(2026, args.getInt("year"))
        }
    }

    @Test
    fun categoryDetailRouteDeliversNameUnchanged() {
        assertDrilldownRoundTrip(CATEGORY_DETAIL_ROUTE, ARG_CATEGORY_NAME, ReportDrilldownRoutes::categoryDetail)
    }

    @Test
    fun merchantDetailRouteDeliversNameUnchanged() {
        assertDrilldownRoundTrip(MERCHANT_DETAIL_ROUTE, ARG_MERCHANT_NAME, ReportDrilldownRoutes::merchantDetail)
    }

    @Test
    fun analysisDetailRouteDeliversTitleAndMerchantIdUnchanged() {
        TRICKY_NAMES.forEach { name ->
            val route = ReportDrilldownRoutes.analysisDetail(AnalysisDimension.MERCHANT, name.lowercase(), 1L, 2L, name)
            val args = assertRoundTrip(ANALYSIS_DETAIL_ROUTE, route, ARG_TITLE, name)
            assertEquals(name.lowercase(), args.getString("dimensionId"))
            assertEquals(1L, args.getLong("startDate"))
            assertEquals(2L, args.getLong("endDate"))
        }
    }

    @Test
    fun analysisDetailRouteKeepsNumericCategoryIdUnchanged() {
        val route = ReportDrilldownRoutes.analysisDetail(AnalysisDimension.CATEGORY, "7", 1L, 2L, "Food")
        val args = assertRoundTrip(ANALYSIS_DETAIL_ROUTE, route, ARG_TITLE, "Food")
        assertEquals("7", args.getString("dimensionId"))
        @Suppress("DEPRECATION")
        assertEquals(AnalysisDimension.CATEGORY, args.getSerializable("dimension"))
    }

    @Test
    fun requireNameArgThrowsWithoutLeakingValueWhenArgumentsAreNull() {
        assertMissingArgThrows(null)
    }

    @Test
    fun requireNameArgThrowsWithoutLeakingValueWhenArgumentIsMissing() {
        assertMissingArgThrows(Bundle().apply { putString(ARG_CATEGORY_NAME, SECRET_VALUE) })
    }

    private fun assertMissingArgThrows(arguments: Bundle?) {
        val error =
            assertThrows(IllegalStateException::class.java) {
                ReportDrilldownRoutes.requireNameArg(arguments, ARG_TITLE)
            }
        val message = error.message.orEmpty()
        assertTrue(message.contains(ARG_TITLE))
        assertFalse(message.contains(SECRET_VALUE))
    }

    private companion object {
        const val SECRET_VALUE = "Salary 100%"
        val TRICKY_NAMES = listOf("100% Fun", "5% off", "A+B", "Food & Drinks", "Rent / EMI", "a b c", "50%", "Q? #1", "Café ₹")
    }
}
