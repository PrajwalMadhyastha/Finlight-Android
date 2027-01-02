package io.pm.finlight.ui.navigation

import android.net.Uri
import android.os.Bundle
import io.pm.finlight.ui.viewmodel.AnalysisDimension

/**
 * Single encode/read point for the report drilldown routes. Senders build routes here (RFC 3986 [Uri.encode],
 * once); Navigation percent-decodes each argument exactly once; receivers read the value with [requireNameArg]
 * and never decode it a second time.
 */
object ReportDrilldownRoutes {
    const val ANALYSIS_DETAIL_ROUTE: String =
        "analysis_detail_screen/{dimension}/{dimensionId}/{startDate}/{endDate}?title={title}"
    const val CATEGORY_DETAIL_ROUTE: String = "category_detail/{categoryName}/{month}/{year}"
    const val MERCHANT_DETAIL_ROUTE: String = "merchant_detail/{merchantName}/{month}/{year}"
    const val ARG_TITLE: String = "title"
    const val ARG_CATEGORY_NAME: String = "categoryName"
    const val ARG_MERCHANT_NAME: String = "merchantName"

    fun analysisDetail(
        dimension: AnalysisDimension,
        dimensionId: String,
        startDate: Long,
        endDate: Long,
        title: String,
    ): String = "analysis_detail_screen/${dimension.name}/${Uri.encode(dimensionId)}/$startDate/$endDate?title=${Uri.encode(title)}"

    fun categoryDetail(
        categoryName: String,
        month: Int,
        year: Int,
    ): String = "category_detail/${Uri.encode(categoryName)}/$month/$year"

    fun merchantDetail(
        merchantName: String,
        month: Int,
        year: Int,
    ): String = "merchant_detail/${Uri.encode(merchantName)}/$month/$year"

    /**
     * Returns the already-decoded [argName] from [arguments] unchanged. Navigation guarantees the argument for a
     * matched destination (non-nullable `NavType.StringType`), so a missing value is a programming error:
     * throws [IllegalStateException] whose message names only [argName] (never the value).
     */
    fun requireNameArg(
        arguments: Bundle?,
        argName: String,
    ): String = checkNotNull(arguments?.getString(argName)) { "Missing nav argument $argName" }
}
