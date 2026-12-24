package com.yourfriendowen.budget

import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** The few file operations the budget needs, so its logic can be tested without a phone. */
interface FileStore {
    fun list(dir: String): List<String>
    fun read(path: String): String?
    /** Must replace the file in one step, so a crash can't leave half of it. */
    fun write(path: String, text: String)
    fun delete(path: String)
}

data class ImportSummary(
    val added: Int = 0,
    val matched: Int = 0,
    val duplicates: Int = 0,
    val noBudget: Int = 0,
    val unreadable: Int = 0,
    val problems: List<String> = emptyList(),
) {
    fun message(): String = buildList {
        add(if (added == 1) "1 new transaction." else "$added new transactions.")
        if (matched > 0) add("$matched matched to ones you had entered.")
        if (duplicates > 0) add("$duplicates already imported.")
        if (noBudget > 0) add("$noBudget skipped: start a budget for their month, then upload the file again.")
        if (unreadable > 0) add("$unreadable rows could not be read.")
        addAll(problems)
    }.joinToString("\n")
}

class BudgetRepo(private val files: FileStore) {
    private val _months = MutableStateFlow<Months>(emptyMap())
    val months: StateFlow<Months> = _months

    /** Set when saved data could not be read. The unreadable file is kept under a new name. */
    val problem = MutableStateFlow<String?>(null)

    init { reload() }

    @Synchronized
    fun reload() {
        _months.value = files.list(DATA_DIR).filter { MONTH_FILE.matches(it) }.mapNotNull { name ->
            val text = files.read("$DATA_DIR/$name") ?: return@mapNotNull null
            runCatching { monthFromJson(text).also { require(name == "${it.ym}.json") { "wrong month" } } }
                .onFailure { error ->
                    files.write("$DATA_DIR/$name.unreadable", text)
                    problem.value = "Could not read $name (${error.message}). A copy was kept as $name.unreadable."
                }.getOrNull()
        }.associateBy { it.ym }
    }

    fun month(ym: YearMonth): Month = _months.value[ym] ?: Month(ym)

    @Synchronized
    fun update(ym: YearMonth, change: (Month) -> Month) = put(change(month(ym)))

    private fun put(month: Month) {
        val sorted = month.copy(txs = month.txs.sortedByDescending { it.date })
        if (sorted == _months.value[month.ym]) return
        // Save first: if this fails, the screen must not show a change that was never kept.
        files.write("$DATA_DIR/${month.ym}.json", sorted.toJson())
        _months.value = _months.value + (month.ym to sorted)
    }

    fun startBudget(ym: YearMonth) = update(ym) {
        if (it.hasBudget) it else it.copy(groups = _months.value.newBudgetFor(ym))
    }

    /** Adds or replaces a transaction, moving it to another month if its date changed. */
    @Synchronized
    fun saveTx(tx: Tx) {
        require(tx.splits.isEmpty() || tx.splits.sumOf { it.amount } == tx.amount) { "splits must add up" }
        val target = YearMonth.from(tx.date)
        val valid = tx.splits.all { month(target).line(it.lineId) != null }
        val saved = if (valid) tx else tx.copy(splits = emptyList())
        val old = _months.value.values.find { m -> m.ym != target && m.txs.any { it.id == tx.id } }
        put(month(target).let { m -> m.copy(txs = m.txs.filterNot { it.id == tx.id } + saved) })
        old?.let { m -> put(m.copy(txs = m.txs.filterNot { it.id == tx.id })) }
    }

    fun deleteTx(tx: Tx) = update(YearMonth.from(tx.date)) { m ->
        m.copy(
            txs = m.txs.filterNot { it.id == tx.id },
            ignoredKeys = m.ignoredKeys + setOfNotNull(tx.importKey),
        )
    }

    /** Puts a transaction back as it was before it was changed or deleted. */
    fun restoreTx(tx: Tx) = update(YearMonth.from(tx.date)) { m ->
        m.copy(txs = m.txs.filterNot { it.id == tx.id } + tx, ignoredKeys = m.ignoredKeys - setOfNotNull(tx.importKey))
    }

    /** The line most recently used for this merchant, if this month still has it. */
    fun suggestLine(tx: Tx): Line? {
        val month = month(YearMonth.from(tx.date))
        val key = payeeKey(tx.payee)
        return _months.value.values.asSequence().flatMap { it.txs }
            .filter { it.splits.size == 1 && it.id != tx.id && (it.amount < 0) == (tx.amount < 0) }
            .filter { payeeKey(it.payee) == key }
            .sortedByDescending { it.date }
            .firstNotNullOfOrNull { past ->
                val id = past.splits.single().lineId
                // Months set up separately have their own lines, so fall back to one with the same name.
                month.line(id) ?: month(YearMonth.from(past.date)).line(id)?.let { old ->
                    month.lines.find { it.name.equals(old.name, ignoreCase = true) }
                }
            }
    }

    @Synchronized
    fun acceptSuggestions(ym: YearMonth): Int {
        val accepted = month(ym).untracked.mapNotNull { tx -> suggestLine(tx)?.let { tx.id to it.id } }.toMap()
        update(ym) { m ->
            m.copy(txs = m.txs.map { tx ->
                accepted[tx.id]?.let { tx.copy(splits = listOf(Split(it, tx.amount))) } ?: tx
            })
        }
        return accepted.size
    }

    /** Imports every waiting bank file. Returns null if there was none. */
    @Synchronized
    fun importWaitingFiles(): ImportSummary? {
        val waiting = files.list(IMPORT_DIR).filterNot { it.startsWith(".") }
        if (waiting.isEmpty()) return null
        return waiting.sorted().fold(ImportSummary()) { total, name ->
            val path = "$IMPORT_DIR/$name"
            val one = try {
                importRows(parseBankCsv(files.read(path).orEmpty()))
            } catch (e: CsvFormatException) {
                ImportSummary(problems = listOf("$name: ${e.message}."))
            }
            // Bank data shouldn't linger on the phone; the original is still on the computer.
            files.delete(path)
            ImportSummary(
                total.added + one.added, total.matched + one.matched, total.duplicates + one.duplicates,
                total.noBudget + one.noBudget, total.unreadable + one.unreadable, total.problems + one.problems,
            )
        }
    }

    private fun importRows(file: BankFile): ImportSummary {
        val work = _months.value.toMutableMap()
        val known = work.values.flatMap { m -> m.txs.mapNotNull { it.importKey } + m.ignoredKeys }.toMutableSet()
        var added = 0; var matched = 0; var duplicates = 0; var noBudget = 0
        // Oldest first, so each row is matched to the nearest hand-entered transaction in order.
        for (row in file.rows.sortedBy { it.date }) {
            val ym = YearMonth.from(row.date)
            if (row.key in known) { duplicates++; continue }
            if (work[ym]?.hasBudget != true) { noBudget++; continue }
            known += row.key
            val typed = work.values.flatMap { it.txs }
                .filter { it.importKey == null && it.amount == row.amount }
                .filter { abs(ChronoUnit.DAYS.between(it.date, row.date)) <= MATCH_DAYS }
                .minByOrNull { abs(ChronoUnit.DAYS.between(it.date, row.date)) }
            if (typed != null) {
                val home = work.getValue(YearMonth.from(typed.date))
                work[home.ym] = home.copy(txs = home.txs.map { if (it.id == typed.id) it.copy(importKey = row.key) else it })
                matched++
            } else {
                val m = work.getValue(ym)
                work[ym] = m.copy(txs = m.txs + Tx(date = row.date, payee = row.payee, amount = row.amount, importKey = row.key))
                added++
            }
        }
        work.values.forEach { if (it != _months.value[it.ym]) put(it) }
        return ImportSummary(added, matched, duplicates, noBudget, file.unreadable)
    }

    /** Writes every transaction to a CSV file and returns its name. */
    fun export(today: LocalDate): String {
        val name = "transactions-$today.csv"
        val text = buildString {
            append("Date,Payee,Amount,Group,Line,Note\n")
            _months.value.values.sortedBy { it.ym }.forEach { m ->
                m.txs.sortedBy { it.date }.forEach { tx ->
                    tx.splits.ifEmpty { listOf(null) }.forEach { split ->
                        val cents = split?.amount ?: tx.amount
                        val amount = csvAmount(cents)
                        val group = split?.let { m.groupOf(it.lineId)?.name }.orEmpty()
                        val line = split?.let { m.line(it.lineId)?.name }.orEmpty()
                        append(listOf(tx.date.toString(), csvCell(tx.payee), amount, csvCell(group), csvCell(line), csvCell(tx.note)).joinToString(","))
                        append('\n')
                    }
                }
            }
        }
        files.write("$EXPORT_DIR/$name", text)
        return name
    }

    /** Writes one month's plan, with no spending in it, and returns the file's name. */
    fun exportPlan(ym: YearMonth): String {
        val month = month(ym)
        val name = "budget-plan-$ym.csv"
        val text = buildString {
            fun row(vararg cells: String) = append(cells.joinToString(",")).append('\n')
            row("Group", "Line", "Planned", "Due or payday", "Savings goal", "Balance remaining")
            month.groups.forEach { group ->
                group.lines.forEach { line ->
                    row(
                        csvCell(group.name), csvCell(line.name), csvAmount(line.planned),
                        month.dueDate(line)?.toString().orEmpty(),
                        if (line.isFund && line.goal > 0) csvAmount(line.goal) else "",
                        if (line.isDebt) _months.value.debtRemaining(ym, line.id)?.let(::csvAmount).orEmpty() else "",
                    )
                }
            }
            row("", "", "", "", "", "")
            row("Total", "Income", csvAmount(month.plannedIncome), "", "", "")
            row("Total", "Spending and saving", csvAmount(month.plannedSpending), "", "", "")
            row("Total", "Left to budget", csvAmount(month.leftToBudget), "", "", "")
        }
        files.write("$EXPORT_DIR/$name", text)
        return name
    }

    fun exportWeek(week: WeekSummary): String {
        val name = "week-${week.start}.txt"
        files.write("$EXPORT_DIR/$name", week.title() + "\n\n" + week.text() + "\n")
        return name
    }

    companion object {
        const val DATA_DIR = "budget"
        const val IMPORT_DIR = "imports"
        const val EXPORT_DIR = "exports"
        const val MATCH_DAYS = 5
        private val MONTH_FILE = Regex("\\d{4}-\\d{2}\\.json")
    }
}
