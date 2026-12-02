package io.pm.finlight

/**
 * Encapsulates contextual metrics for a credit card account, computed from the account's
 * optional configured credit limit, billing cycle anchor day, and transactions within the active cycle.
 *
 * @property creditLimit The total credit limit assigned to the card, if configured.
 * @property billingCycleDay The day of month (1..31) on which the billing cycle starts.
 * @property currentCycleSpend Total net personal spend (expenses - refunds/credits) in the active cycle.
 * @property availableLimit Remaining credit headroom (creditLimit - currentCycleUnbilled), or null if no limit.
 * @property utilizationPercentage Credit utilization ratio computed against [currentCycleUnbilled], expressed as a percentage (0..100+), or null if no limit.
 * @property cycleStartDate Timestamp in milliseconds for the start of the active billing cycle.
 * @property cycleEndDate Timestamp in milliseconds for the end of the active billing cycle.
 * @property daysRemainingInCycle Number of days remaining until the active billing cycle closes.
 * @property currentCycleUnbilled Total unbilled liability in the active cycle (defaults to [currentCycleSpend]).
 * @property excludedAndRepaidAmount Portion of [currentCycleUnbilled] attributable to excluded spend or un-offset repayments, clamped to at least 0.0.
 */
data class CreditCardMetrics(
    val creditLimit: Double? = null,
    val billingCycleDay: Int,
    val currentCycleSpend: Double,
    val availableLimit: Double? = null,
    val utilizationPercentage: Float? = null,
    val cycleStartDate: Long,
    val cycleEndDate: Long,
    val daysRemainingInCycle: Int,
    val currentCycleUnbilled: Double = currentCycleSpend,
) {
    val excludedAndRepaidAmount: Double
        get() = (currentCycleUnbilled - currentCycleSpend).coerceAtLeast(0.0)
}
