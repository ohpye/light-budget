package com.yourfriendowen.budget

import java.time.LocalDate
import java.time.YearMonth

data class WeekLine(val name: String, val spent: Long, val left: Long?)
data class UpcomingBill(val due: LocalDate, val name: String, val amount: Long)

/**
 * A week of the budget to show someone else. Has line names and totals, never where the money
 * was spent, so sharing it doesn't share individual purchases.
 */
data class WeekSummary(
    val start: LocalDate,
    val received: Long,
    val lines: List<WeekLine>,
    val untracked: Int,
    val bills: List<UpcomingBill>,
) {
    val end: LocalDate get() = start.plusDays(6)
    val spent: Long get() = lines.sumOf { it.spent }

    fun title() = "Budget, ${start.label()} to ${end.label()}"

    fun text(maxLines: Int = Int.MAX_VALUE): String = buildList {
        add("Received ${formatMoney(received)}")
        add("Spent ${formatMoney(spent)}")
        if (untracked > 0) add("Not counted yet: $untracked to track")
        if (lines.isNotEmpty()) add("")
        lines.take(maxLines).forEach { add("${it.name} ${formatMoney(it.spent)}" + it.left.leftText()) }
        val rest = lines.drop(maxLines)
        if (rest.isNotEmpty()) add("${rest.size} more ${formatMoney(rest.sumOf { it.spent })}")
        if (bills.isNotEmpty()) {
            add("")
            add("Due in the next 7 days")
            bills.take(maxLines).forEach { add("${it.due.label()} ${it.name} ${formatMoney(it.amount)}") }
            if (bills.size > maxLines) add("${bills.size - maxLines} more ${formatMoney(bills.drop(maxLines).sumOf { it.amount })}")
        }
    }.joinToString("\n")

    /** Shortened, smallest amounts first, until it fits in one code. */
    fun emailLink(): String {
        fun link(maxLines: Int) = emailLink(title(), text(maxLines))
        return (maxOf(lines.size, bills.size) downTo 0).asSequence().map(::link).firstOrNull { it.length <= MAX_WEEK_LINK } ?: link(0)
    }
}

private fun Long?.leftText() = when {
    this == null -> ""
    this < 0 -> " (${formatMoney(-this)} over)"
    else -> " (${formatMoney(this)} left)"
}

/** Weeks run Sunday to Saturday. */
fun weekStart(date: LocalDate): LocalDate = date.minusDays((date.dayOfWeek.value % 7).toLong())

fun weekSummary(months: Months, start: LocalDate, today: LocalDate): WeekSummary {
    val end = start.plusDays(6)
    val asOf = if (today in start..end) today else end
    // What was left at the end of that week, not what is left now.
    val then: Months = months.mapValues { (_, m) -> m.copy(txs = m.txs.filter { it.date <= end }) }
    val current = then[YearMonth.from(asOf)]
    val week = then.values.filter { it.hasBudget }.sortedByDescending { it.ym }
        .map { m -> m.copy(txs = m.txs.filter { it.date >= start }) }

    val lines = week.flatMap { m -> m.groups.filterNot { it.isIncome }.flatMap { it.lines }.map { it to m.actual(it.id) } }
        .groupBy { (line, _) -> line.id }.values
        .map { same ->
            val line = same.first().first
            WeekLine(line.name, same.sumOf { it.second }, current?.line(line.id)?.let { then.available(current.ym, it.id) })
        }
        .filter { it.spent != 0L }.sortedByDescending { it.spent }

    val soon = end.plusDays(1)..end.plusDays(7)
    val bills = listOf(YearMonth.from(soon.start), YearMonth.from(soon.endInclusive)).distinct().flatMap { ym ->
        val budget = months.budgetOrDraft(ym)
        budget.groups.filterNot { it.isIncome }.flatMap { it.lines }.filter { it.planned > 0 }
            .mapNotNull { line ->
                val due = budget.dueDate(line)?.takeIf { it in soon } ?: return@mapNotNull null
                val owed = line.planned - budget.actual(line.id)
                if (owed > 0) UpcomingBill(due, line.name, owed) else null
            }
    }.sortedBy { it.due }

    return WeekSummary(start, week.sumOf { it.totalReceived }, lines, week.sumOf { it.untracked.size }, bills)
}
