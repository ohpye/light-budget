package com.yourfriendowen.budget

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import java.time.LocalDate
import java.time.YearMonth
import kotlin.math.abs

class TransactionsScreen(activity: SealedLightActivity, private val ym: YearMonth) : BudgetScreen<Unit>(activity) {
    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val month = months[ym] ?: Month(ym)
        val untracked = month.untracked
        val suggestions = untracked.mapNotNull { tx -> repo.suggestLine(tx)?.let { tx.id to it.name } }.toMap()
        Page(
            ym.label(),
            bottom = listOf(LightBarButton.Text("ADD") {
                val today = LocalDate.now()
                navigateTo({ TransactionScreen(it, null, if (YearMonth.from(today) == ym) today else ym.atDay(1)) })
            }),
        ) {
            if (month.txs.isEmpty()) ItemRow("No transactions yet")
            if (untracked.isNotEmpty()) {
                Heading("New", untracked.size.toString())
                ItemRow("Go through them one by one", onClick = { navigateTo({ SortScreen(it, ym) }) })
                if (suggestions.isNotEmpty()) {
                    ItemRow("Accept all suggestions", suggestions.size.toString(), onClick = { repo.acceptSuggestions(ym) })
                }
                untracked.forEach { tx ->
                    val hint = suggestions[tx.id]?.let { " · $it?" }.orEmpty()
                    ItemRow(tx.payee, formatMoney(tx.amount), tx.date.label() + hint, onClick = { open(tx) })
                }
            }
            val tracked = month.txs.filter { it.isTracked }
            if (tracked.isNotEmpty()) Heading("Tracked")
            tracked.forEach { tx ->
                val lines = tx.splits.mapNotNull { month.line(it.lineId)?.name }.joinToString(", ")
                ItemRow(tx.payee, formatMoney(tx.amount), "${tx.date.label()} · $lines", onClick = { open(tx) })
            }
        }
    }

    private fun open(tx: Tx) = navigateTo({ TransactionScreen(it, tx, tx.date) })
}

/** Adds a transaction, or edits [original]. Nothing is saved until SAVE. */
class TransactionScreen(activity: SealedLightActivity, private val original: Tx?, date: LocalDate) : BudgetScreen<Unit>(activity) {
    private var isIncome by mutableStateOf((original?.amount ?: -1) > 0)
    private var cents by mutableStateOf(abs(original?.amount ?: 0))
    private var payee by mutableStateOf(original?.payee.orEmpty())
    private var date by mutableStateOf(date)
    private var note by mutableStateOf(original?.note.orEmpty())

    /** Line and amount, always positive here; the sign is added when saving. */
    private var splits by mutableStateOf(original?.splits.orEmpty().map { it.copy(amount = abs(it.amount)) })

    private val ym get() = YearMonth.from(date)
    private val sign get() = if (isIncome) 1 else -1

    private fun pickLine(onPicked: (String) -> Unit) {
        val groups = repo.month(ym).groups
        // Money in usually belongs to income, but a refund belongs to the line it came from.
        val ordered = if (isIncome) groups.sortedByDescending { it.isIncome } else groups.filterNot { it.isIncome }
        val sections = ordered.filter { it.lines.isNotEmpty() }.map { g -> g.name to g.lines.map { it.id to it.name } }
        if (sections.isEmpty()) App.message.value = "Start a budget for ${ym.label()} first."
        else navigateTo({ PickScreen(it, "Budget line", sections) }) { onPicked(it) }
    }

    private fun save() {
        val assigned = splits.sumOf { it.amount }
        when {
            cents == 0L -> App.message.value = "Enter an amount."
            splits.isNotEmpty() && assigned != cents ->
                App.message.value = "The split adds up to ${formatMoney(assigned)}, not ${formatMoney(cents)}."
            else -> {
                val base = original ?: Tx(date = date, payee = "", amount = 0)
                repo.saveTx(
                    base.copy(
                        date = date,
                        payee = payee.ifEmpty { splits.firstOrNull()?.let { repo.month(ym).line(it.lineId)?.name } ?: "No name" },
                        amount = cents * sign,
                        splits = splits.filter { it.amount != 0L }.map { it.copy(amount = it.amount * sign) },
                        note = note,
                    ),
                )
                goBack()
            }
        }
    }

    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val month = months[ym] ?: Month(ym)
        Page(if (original == null) "New transaction" else "Transaction", bottom = listOf(LightBarButton.Text("SAVE") { save() })) {
            ItemRow("Amount", formatMoney(cents), onClick = {
                askAmount("Amount", cents) { entered ->
                    // With one line there is nothing to divide, so keep them equal.
                    if (splits.size == 1) splits = listOf(splits.single().copy(amount = entered))
                    cents = entered
                }
            })
            ItemRow("Type", if (isIncome) "Money in" else "Money out", onClick = {
                isIncome = !isIncome
                if (!isIncome) splits = splits.filterNot { month.groupOf(it.lineId)?.isIncome == true }
            })
            ItemRow("Where", payee.ifEmpty { "Add" }, onClick = { askText("Where", payee) { payee = it } })
            ItemRow("Date", date.label(), onClick = { navigateTo({ DateScreen(it, date) }) { date = it } })

            Heading("Budget line")
            if (splits.isEmpty()) {
                val probe = Tx(id = original?.id ?: "new", date = date, payee = payee, amount = sign.toLong())
                val suggestion = if (payee.isEmpty()) null else repo.suggestLine(probe)
                if (suggestion != null) ItemRow("Use ${suggestion.name}", onClick = { splits = listOf(Split(suggestion.id, cents)) })
                ItemRow("Choose a line", onClick = { pickLine { splits = listOf(Split(it, cents)) } })
            }
            splits.forEachIndexed { i, split ->
                ItemRow(month.line(split.lineId)?.name ?: "Not in ${ym.label()}", formatMoney(split.amount), onClick = {
                    if (splits.size == 1) pickLine { splits = listOf(Split(it, cents)) }
                    else askAmount(month.line(split.lineId)?.name.orEmpty(), split.amount) { entered ->
                        // Entering zero takes the line out of the split.
                        val changed = splits.toMutableList().apply { if (entered == 0L) removeAt(i) else set(i, split.copy(amount = entered)) }
                        splits = if (changed.size == 1) listOf(changed.single().copy(amount = cents)) else changed
                    }
                })
            }
            if (splits.isNotEmpty()) {
                ItemRow("Split with another line", onClick = {
                    pickLine { id ->
                        if (splits.none { it.lineId == id }) {
                            val left = (cents - splits.sumOf { it.amount }).coerceAtLeast(0)
                            splits = splits + Split(id, left)
                        }
                    }
                })
                val left = cents - splits.sumOf { it.amount }
                if (left != 0L) ItemRow(if (left > 0) "Left to split" else "Split is over by", formatMoney(abs(left)))
            }

            Heading("More")
            ItemRow("Note", note.ifEmpty { "Add" }, onClick = { askText("Note", note) { note = it } })
            if (original != null) {
                ItemRow("Delete", onClick = {
                    confirm("Delete this transaction?", "DELETE") {
                        repo.deleteTx(original)
                        goBack()
                    }
                })
            }
        }
    }
}
