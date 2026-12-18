package io.pm.finlight.ui.components

import android.os.Build
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
import io.pm.finlight.TestApplication
import io.pm.finlight.ui.assertTextCount
import io.pm.finlight.ui.assertTextsAbsent
import io.pm.finlight.ui.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE], application = TestApplication::class)
class ModernTrendChartPrivacyTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val sampleChartData =
        BarData(
            BarDataSet(listOf(BarEntry(0f, 82000f)), "Income"),
            BarDataSet(listOf(BarEntry(0f, 31000f)), "Expense"),
        ) to listOf("Nov")

    private fun renderChart(isPrivacyModeEnabled: Boolean) {
        composeTestRule.setThemedContent(isPrivacyModeEnabled) {
            ModernTrendChart(chartData = sampleChartData)
        }
    }

    @Test
    fun privacyOn_yAxisLabelsAreMasked() {
        renderChart(isPrivacyModeEnabled = true)
        composeTestRule.assertTextsAbsent("22.5K", "45.0K", "67.5K", "90.0K")
        composeTestRule.assertTextCount("0", 0)
        composeTestRule.assertTextCount(MASKED_NUMBER_TEXT, 5)
        composeTestRule.assertTextCount("Income", 1)
        composeTestRule.assertTextCount("Expense", 1)
        composeTestRule.assertTextCount("Nov", 1)
    }

    @Test
    fun privacyOff_yAxisLabelsShowAmounts() {
        renderChart(isPrivacyModeEnabled = false)
        listOf("0", "22.5K", "45.0K", "67.5K", "90.0K").forEach { label ->
            composeTestRule.assertTextCount(label, 1)
        }
        composeTestRule.assertTextCount(MASKED_NUMBER_TEXT, 0)
    }
}
