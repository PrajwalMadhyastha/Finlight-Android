package io.pm.finlight.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import io.pm.finlight.ui.theme.LocalPrivacyMode
import java.text.NumberFormat
import java.util.Locale

/** Placeholder shown in place of a currency amount while Privacy Mode is enabled. */
const val MASKED_CURRENCY_TEXT = "₹ ****"

/** Placeholder shown in place of a plain number while Privacy Mode is enabled. */
const val MASKED_NUMBER_TEXT = "****"

/**
 * Formats [amount] with [format], or returns [MASKED_CURRENCY_TEXT] when [isPrivacyMode] is on.
 *
 * Use this for amounts embedded inside compound strings (e.g. "Target: ₹5,000.00") where a
 * standalone [PrivacyAwareText] cannot be used without breaking the sentence apart.
 */
fun formatPrivacyAwareCurrency(
    amount: Number,
    isPrivacyMode: Boolean,
    format: NumberFormat,
): String = if (isPrivacyMode) MASKED_CURRENCY_TEXT else format.format(amount)

/** Accessibility label announced instead of a masked amount while Privacy Mode is enabled. */
const val HIDDEN_BALANCE_DESCRIPTION = "Hidden balance"

private val SMS_NUMBER_REGEX = Regex("""\d[\d,]*(?:\.\d+)?""")

/**
 * Applies the Privacy Mode accessibility label to a text node when [isPrivacyMode] is on.
 *
 * With no [text], the whole node is announced as [HIDDEN_BALANCE_DESCRIPTION]. For a compound
 * sentence, pass the rendered [text]: every [MASKED_CURRENCY_TEXT] token in it is announced as
 * "hidden balance" so the surrounding words stay intelligible to TalkBack.
 */
fun Modifier.privacyAmountSemantics(
    isPrivacyMode: Boolean,
    text: String? = null,
): Modifier {
    if (!isPrivacyMode) return this
    val description = text?.replace(MASKED_CURRENCY_TEXT, HIDDEN_BALANCE_DESCRIPTION.lowercase()) ?: HIDDEN_BALANCE_DESCRIPTION
    return semantics { contentDescription = description }
}

/**
 * Returns [smsBody] with every numeric run (amounts, balances, account digits) replaced by
 * [MASKED_NUMBER_TEXT] when [isPrivacyMode] is on, so raw bank SMS text cannot leak figures.
 */
fun maskSmsBodyForPrivacy(
    smsBody: String,
    isPrivacyMode: Boolean,
): String = if (isPrivacyMode) SMS_NUMBER_REGEX.replace(smsBody, MASKED_NUMBER_TEXT) else smsBody

/**
 * A composable that displays a currency amount, automatically obscuring it
 * with placeholders when Privacy Mode is enabled.
 *
 * @param amount The numerical amount to display.
 * @param isPrivacyMode A boolean indicating if privacy mode is active. Defaults to [LocalPrivacyMode.current].
 * @param modifier The Modifier to be applied to this layout node.
 * @param color The color of the text.
 * @param fontWeight The typeface thickness to use when painting the text.
 * @param textAlign The alignment of the text within the lines of the paragraph.
 * @param style The text style to be applied to the text.
 * @param prefix A string to prepend to the formatted amount (e.g., "Total: ").
 * @param suffix A string to append to the formatted amount (e.g., " left").
 * @param isCurrency A boolean to indicate if the amount is a currency value.
 * @param maximumFractionDigits Maximum number of digits allowed in the fraction portion of the amount.
 * @param minimumFractionDigits Minimum number of digits allowed in the fraction portion of the amount.
 * @param maxLines Maximum number of lines for the text to span.
 * @param overflow How visual overflow should be handled.
 */
@Composable
fun PrivacyAwareText(
    amount: Number,
    isPrivacyMode: Boolean = LocalPrivacyMode.current,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight? = null,
    textAlign: TextAlign? = null,
    style: TextStyle = LocalTextStyle.current,
    prefix: String = "",
    suffix: String = "",
    isCurrency: Boolean = true,
    maximumFractionDigits: Int = 0,
    minimumFractionDigits: Int = maximumFractionDigits,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val currencyFormat =
        remember(maximumFractionDigits, minimumFractionDigits) {
            NumberFormat.getCurrencyInstance(Locale.forLanguageTag("en-IN")).apply {
                this.maximumFractionDigits = maximumFractionDigits
                this.minimumFractionDigits = minimumFractionDigits
            }
        }
    val numberFormat =
        remember(maximumFractionDigits, minimumFractionDigits) {
            NumberFormat.getNumberInstance(Locale.forLanguageTag("en-IN")).apply {
                this.maximumFractionDigits = maximumFractionDigits
                this.minimumFractionDigits = minimumFractionDigits
            }
        }

    val textToShow =
        if (isPrivacyMode) {
            prefix + (if (isCurrency) MASKED_CURRENCY_TEXT else MASKED_NUMBER_TEXT) + suffix
        } else {
            prefix +
                (
                    if (isCurrency) {
                        currencyFormat.format(amount)
                    } else {
                        numberFormat.format(amount)
                    }
                ) + suffix
        }

    Text(
        text = textToShow,
        modifier = modifier.privacyAmountSemantics(isPrivacyMode),
        color = color,
        fontWeight = fontWeight,
        textAlign = textAlign,
        style = style,
        maxLines = maxLines,
        overflow = overflow,
    )
}
