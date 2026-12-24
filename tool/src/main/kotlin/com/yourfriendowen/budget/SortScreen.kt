package com.yourfriendowen.budget

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import java.time.YearMonth

/** Goes through new transactions one at a time: tap a line and the next one appears. */
class SortScreen(activity: SealedLightActivity, private val ym: YearMonth) : BudgetScreen<Unit>(activity) {
    private var skipped by mutableStateOf(emptySet<String>())

    /** The last transaction as it was, so one wrong tap is easy to take back. */
    private var last by mutableStateOf<Tx?>(null)

    private fun assign(tx: Tx, lineId: String) {
        repo.saveTx(tx.copy(splits = listOf(Split(lineId, tx.amount))))
        last = tx
    }

    private fun undo() {
        last?.let(repo::restoreTx)
        last = null
    }

    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val month = months[ym] ?: Month(ym)
        val waiting = month.untracked.filterNot { it.id in skipped }
        val tx = waiting.firstOrNull()
        Page(
            if (tx == null) "New transactions" else "${waiting.size} to go",
            right = if (last != null) LightBarButton.Text("UNDO") { undo() } else null,
            scroll = false,
            bottom = if (tx == null) emptyList() else listOf(
                LightBarButton.Text("SKIP") { skipped = skipped + tx.id; last = null },
                LightBarButton.Text("SPLIT") { last = null; navigateTo({ TransactionScreen(it, tx, tx.date) }) },
                LightBarButton.Text("DELETE") { repo.deleteTx(tx); last = tx },
            ),
        ) {
            if (tx == null) Finished(month.untracked.size)
            else {
                LightText(formatMoney(tx.amount), LightTextVariant.Heading, Modifier.fillMaxWidth(), align = TextAlign.Center, maxLines = 1)
                LightText(tx.payee, LightTextVariant.Paragraph, Modifier.fillMaxWidth(), align = TextAlign.Center, maxLines = 1, overflow = TextOverflow.Ellipsis)
                LightText(tx.date.label(), LightTextVariant.Superfine, Modifier.fillMaxWidth(), align = TextAlign.Center, lighten = true)
                // a new list for each transaction, so it starts at the top again
                key(tx.id) {
                    LightScrollView(Modifier.weight(1f).fillMaxWidth()) { Lines(months, month, tx) }
                }
            }
        }
    }

    @Composable
    private fun Finished(left: Int) {
        LightText(if (left == 0) "All caught up." else "That's all but the $left you skipped.", LightTextVariant.Paragraph)
        if (left > 0) ItemRow("Go through them again", onClick = { skipped = emptySet() })
        ItemRow("Done", onClick = { goBack() })
    }

    @Composable
    private fun ColumnScope.Lines(months: Months, month: Month, tx: Tx) {
        val row: @Composable (Line) -> Unit = { line ->
            val isIncome = month.groupOf(line.id)?.isIncome == true
            ItemRow(line.name, if (isIncome) null else "${formatMoney(months.available(ym, line.id))} left", onClick = { assign(tx, line.id) })
        }
        repo.suggestLine(tx)?.let { Heading("Suggested"); row(it) }
        // Money in is usually income, but a refund belongs to the line it came from.
        val groups = if (tx.amount > 0) month.groups.sortedByDescending { it.isIncome } else month.groups.filterNot { it.isIncome }
        groups.filter { it.lines.isNotEmpty() }.forEach { group ->
            Heading(group.name)
            group.lines.forEach { row(it) }
        }
    }
}
