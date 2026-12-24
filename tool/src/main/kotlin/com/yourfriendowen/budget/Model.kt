package com.yourfriendowen.budget

import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID

// All money is in whole cents, so sums are always exact.

data class Line(
    val id: String = newId(),
    val name: String,
    val planned: Long = 0,
    /** Day of the month a bill is due, or a paycheck arrives. 31 means the last day in shorter months. */
    val dueDay: Int? = null,
    val remind: Boolean = false,
    /** A fund keeps its leftover money from month to month. */
    val isFund: Boolean = false,
    val goal: Long = 0,
    /** Money already in the fund when this month began to be tracked. Not copied to later months. */
    val startBalance: Long = 0,
    /** A debt has a balance that goes down as payments are tracked. Never also a fund. */
    val isDebt: Boolean = false,
    /** What was owed as this month began, in months where the user entered a balance. */
    val debtStart: Long? = null,
    /** The least that must be paid each month. Null means whatever is planned. */
    val debtMinimum: Long? = null,
    /** Yearly interest in hundredths of a percent: 2499 is 24.99%. Only used to estimate dates. */
    val debtRate: Long = 0,
)

data class Group(
    val id: String = newId(),
    val name: String,
    val isIncome: Boolean = false,
    val lines: List<Line> = emptyList(),
)

/** Part of a transaction assigned to a budget line. Has the same sign as the transaction. */
data class Split(val lineId: String, val amount: Long)

data class Tx(
    val id: String = newId(),
    val date: LocalDate,
    val payee: String,
    /** Negative is money out, positive is money in. */
    val amount: Long,
    val splits: List<Split> = emptyList(),
    val note: String = "",
    /** Identifies the bank row this came from, so importing it again adds nothing. */
    val importKey: String? = null,
) {
    val isTracked: Boolean get() = splits.isNotEmpty()
}

data class Month(
    val ym: YearMonth,
    val groups: List<Group> = emptyList(),
    val txs: List<Tx> = emptyList(),
    /** Bank rows the user deleted, which stay deleted on the next import. */
    val ignoredKeys: Set<String> = emptySet(),
) {
    val hasBudget: Boolean get() = groups.isNotEmpty()
    val lines: List<Line> get() = groups.flatMap { it.lines }
    val untracked: List<Tx> get() = txs.filterNot { it.isTracked }

    fun line(id: String): Line? = lines.find { it.id == id }
    fun groupOf(lineId: String): Group? = groups.find { g -> g.lines.any { it.id == lineId } }

    val plannedIncome: Long get() = groups.filter { it.isIncome }.sumOf { g -> g.lines.sumOf { it.planned } }
    val plannedSpending: Long get() = groups.filterNot { it.isIncome }.sumOf { g -> g.lines.sumOf { it.planned } }

    /** Zero-based budgeting: the goal is for this to be exactly 0. */
    val leftToBudget: Long get() = plannedIncome - plannedSpending

    /** Received for an income line; spent, less refunds, for any other line. Never affected by other months. */
    fun actual(lineId: String): Long {
        val net = txs.sumOf { tx -> tx.splits.filter { it.lineId == lineId }.sumOf { it.amount } }
        return if (groupOf(lineId)?.isIncome == true) net else -net
    }

    fun actual(group: Group): Long = group.lines.sumOf { actual(it.id) }
    val totalReceived: Long get() = groups.filter { it.isIncome }.sumOf { actual(it) }
    val totalSpent: Long get() = groups.filterNot { it.isIncome }.sumOf { actual(it) }

    fun dueDate(line: Line): LocalDate? = line.dueDay?.let { ym.atDay(it.coerceIn(1, ym.lengthOfMonth())) }

    fun mapLine(id: String, change: (Line) -> Line): Month =
        copy(groups = groups.map { g -> g.copy(lines = g.lines.map { if (it.id == id) change(it) else it }) })

    fun mapGroup(id: String, change: (Group) -> Group): Month =
        copy(groups = groups.map { if (it.id == id) change(it) else it })

    /** Transactions on a removed line go back to being untracked, rather than disappearing. */
    fun removeLines(ids: Set<String>): Month = copy(
        groups = groups.map { g -> g.copy(lines = g.lines.filterNot { it.id in ids }) },
        txs = txs.map { tx -> if (tx.splits.any { it.lineId in ids }) tx.copy(splits = emptyList()) else tx },
    )

    fun removeGroup(id: String): Month {
        val group = groups.find { it.id == id } ?: return this
        return removeLines(group.lines.map { it.id }.toSet()).let { m ->
            m.copy(groups = m.groups.filterNot { it.id == id })
        }
    }
}

typealias Months = Map<YearMonth, Month>

/** What is left on a line this month. For a fund, includes what earlier months left in it. */
fun Months.available(ym: YearMonth, lineId: String): Long {
    val month = this[ym] ?: return 0
    val line = month.line(lineId) ?: return 0
    val thisMonth = line.planned - month.actual(lineId)
    if (!line.isFund) return thisMonth
    return thisMonth + line.startBalance + fundCarriedIn(ym, lineId)
}

fun Months.fundCarriedIn(ym: YearMonth, lineId: String): Long =
    values.filter { it.ym < ym }.sumOf { m ->
        val line = m.line(lineId)
        if (line == null || !line.isFund) 0 else line.startBalance + line.planned - m.actual(lineId)
    }

/** A new month starts from the closest earlier budget: same lines and plans, no transactions. */
fun Months.newBudgetFor(ym: YearMonth): List<Group> {
    val previous = values.filter { it.ym < ym && it.hasBudget }.maxByOrNull { it.ym } ?: return starterGroups()
    return previous.groups.map { g -> g.copy(lines = g.lines.map { it.copy(startBalance = 0, debtStart = null) }) }
}

/** The month's budget, or what it would start as if it hasn't been set up yet. */
fun Months.budgetOrDraft(ym: YearMonth): Month =
    this[ym]?.takeIf { it.hasBudget } ?: Month(ym, if (isEmpty()) emptyList() else newBudgetFor(ym))

fun starterGroups(): List<Group> {
    fun group(name: String, vararg lines: String) = Group(name = name, lines = lines.map { Line(name = it) })
    return listOf(
        group("Income", "Paycheck 1", "Paycheck 2").copy(isIncome = true),
        group("Giving", "Giving"),
        Group(name = "Savings", lines = listOf(Line(name = "Emergency fund", isFund = true))),
        group("Housing", "Mortgage or rent", "Electricity", "Water", "Internet"),
        group("Transportation", "Gas", "Maintenance"),
        group("Food", "Groceries", "Restaurants"),
        group("Personal", "Clothing", "Phone", "Fun money", "Subscriptions"),
        group("Health", "Medicine and doctor"),
        group("Insurance", "Auto insurance", "Life insurance"),
        group("Debt", "Credit card"),
    )
}

fun newId(): String = UUID.randomUUID().toString().take(13)

fun YearMonth.label(): String = format(DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US))
fun YearMonth.shortLabel(): String = format(DateTimeFormatter.ofPattern("MMM yyyy", Locale.US))
fun LocalDate.label(): String = format(DateTimeFormatter.ofPattern("MMM d", Locale.US))

fun formatMoney(cents: Long): String {
    val abs = kotlin.math.abs(cents)
    val dollars = (abs / 100).toString().reversed().chunked(3).joinToString(",").reversed()
    return (if (cents < 0) "-$" else "$") + dollars + "." + (abs % 100).toString().padStart(2, '0')
}

/** Hundredths of a percent, so 2499 is 24.99%. */
fun formatPercent(rate: Long): String = "${rate / 100}.${(rate % 100).toString().padStart(2, '0')}%"

/** Moves the matching item one place earlier. */
fun <T> List<T>.movedUp(matches: (T) -> Boolean): List<T> {
    val i = indexOfFirst(matches)
    if (i <= 0) return this
    return toMutableList().apply { add(i - 1, removeAt(i)) }
}

/** Moves the matching item one place later. */
fun <T> List<T>.movedDown(matches: (T) -> Boolean): List<T> = asReversed().movedUp(matches).asReversed().toList()
