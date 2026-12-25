package io.pm.finlight.ui.common

import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import io.pm.finlight.Account
import io.pm.finlight.Category
import io.pm.finlight.ui.screens.addtransaction.ComposerSheet
import io.pm.finlight.ui.screens.transactiondetail.SheetContent

val CategorySaver: Saver<Category?, Any> =
    listSaver(
        save = { category ->
            if (category == null) {
                emptyList()
            } else {
                listOf(category.id, category.name, category.iconKey, category.colorKey)
            }
        },
        restore = { list ->
            if (list.isEmpty()) {
                null
            } else {
                Category(
                    id = list[0] as Int,
                    name = list[1] as String,
                    iconKey = list[2] as String,
                    colorKey = list[3] as String,
                )
            }
        },
    )

val AccountSaver: Saver<Account?, Any> =
    listSaver(
        save = { account ->
            if (account == null) {
                emptyList()
            } else {
                val creditLimit = account.creditLimit
                listOf(
                    account.id,
                    account.name,
                    account.type,
                    if (creditLimit != null) creditLimit.toString() else "",
                    account.billingCycleDay ?: -1,
                    account.displayOrder,
                )
            }
        },
        restore = { list ->
            if (list.isEmpty()) {
                null
            } else {
                val limitStr = list[3] as String
                val billingDay = list[4] as Int
                val displayOrder = if (list.size > 5) list[5] as Int else 0
                Account(
                    id = list[0] as Int,
                    name = list[1] as String,
                    type = list[2] as String,
                    creditLimit = limitStr.toDoubleOrNull(),
                    billingCycleDay = if (billingDay == -1) null else billingDay,
                    displayOrder = displayOrder,
                )
            }
        },
    )

/** Saves only the merchant sheet (its query is held by the parent); every other composer sheet restores closed. */
val ComposerSheetSaver: Saver<ComposerSheet?, String> =
    Saver(
        save = { sheet ->
            when (sheet) {
                ComposerSheet.Merchant -> MERCHANT_SHEET_KEY
                ComposerSheet.Category, ComposerSheet.Account, ComposerSheet.Tags, ComposerSheet.Notes, ComposerSheet.History, null -> null
            }
        },
        restore = { key -> if (key == MERCHANT_SHEET_KEY) ComposerSheet.Merchant else null },
    )

/** Saves only the merchant sheet (its query is held by the parent); every other detail sheet restores closed. */
val TransactionDetailSheetSaver: Saver<SheetContent?, String> =
    Saver(
        save = { sheet ->
            when (sheet) {
                SheetContent.Merchant -> MERCHANT_SHEET_KEY
                SheetContent.Amount, SheetContent.Notes, SheetContent.Account, SheetContent.Category, SheetContent.Tags, null -> null
            }
        },
        restore = { key -> if (key == MERCHANT_SHEET_KEY) SheetContent.Merchant else null },
    )

private const val MERCHANT_SHEET_KEY = "merchant"
