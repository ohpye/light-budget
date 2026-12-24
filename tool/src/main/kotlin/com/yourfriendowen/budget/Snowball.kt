package com.yourfriendowen.budget

import java.time.YearMonth

/**
 * What is still owed on a debt after the payments tracked through [ym], or null if no balance has
 * been entered. Counts from the last time the user entered a balance, so correcting it to match a
 * statement, which adds interest and fees, starts the count over.
 */
fun Months.debtRemaining(ym: YearMonth, lineId: String): Long? = debtOwed(ym, lineId, countThisMonth = true)

private fun Months.debtOwed(ym: YearMonth, lineId: String, countThisMonth: Boolean): Long? {
    val from = values.filter { it.ym <= ym && it.line(lineId)?.debtStart != null }.maxByOrNull { it.ym } ?: return null
    val paid = values.filter { it.ym >= from.ym && (it.ym < ym || countThisMonth && it.ym == ym) }.sumOf { it.actual(lineId) }
    return (from.line(lineId)!!.debtStart!! - paid).coerceAtLeast(0)
}

/** Sets what is owed right now. Payments already tracked this month are not taken off again. */
fun Month.withDebtBalance(lineId: String, owedNow: Long): Month =
    mapLine(lineId) { it.copy(isDebt = true, isFund = false, debtStart = owedNow + actual(lineId)) }

/** One debt in the snowball. [payment] is what the snowball puts toward it this month. */
data class SnowballDebt(val line: Line, val remaining: Long, val payment: Long, val paidOffBy: YearMonth?)

data class Snowball(
    /** Smallest balance first. The first one that isn't finished gets everything above the minimums. */
    val debts: List<SnowballDebt>,
    val paidOff: List<Line>,
    val withoutBalance: List<Line>,
    /** Everything planned for debt this month. It stays the same as debts are finished. */
    val monthly: Long,
    /** Null if the payments never catch up with the interest. */
    val debtFreeBy: YearMonth?,
) {
    val totalRemaining: Long get() = debts.sumOf { it.remaining }
    val focus: SnowballDebt? get() = debts.find { it.remaining > 0 }

    /** Whether the month's plan is different from what the snowball would do. */
    val changesPlan: Boolean get() = debts.any { it.payment != it.line.planned } || paidOff.any { it.planned > 0 }
}

private const val MAX_MONTHS = 600

/** Minimums first, then whatever is left to the first debt, then the next. [debts] is minimum to balance. */
internal fun splitPayments(total: Long, debts: List<Pair<Long, Long>>): List<Long> {
    val payments = debts.map { (minimum, balance) -> minOf(minimum, balance) }.toMutableList()
    var left = total - payments.sum()
    debts.forEachIndexed { i, (_, balance) ->
        val more = minOf(left, balance - payments[i]).coerceAtLeast(0)
        payments[i] += more
        left -= more
    }
    return payments
}

fun Months.snowball(ym: YearMonth): Snowball {
    val month = this[ym] ?: Month(ym)
    val (known, withoutBalance) = month.lines.filter { it.isDebt }.partition { debtRemaining(ym, it.id) != null }
    // Order by what was owed as the month began, so paying one down mid-month doesn't reshuffle the plan.
    val owed = known.associateWith { debtOwed(ym, it.id, countThisMonth = false)!! }
    val (active, paidOff) = known.partition { owed.getValue(it) > 0 }
    val order = active.sortedBy { owed.getValue(it) }
    val minimums = order.map { it.debtMinimum ?: it.planned }
    val monthly = known.sumOf { it.planned }

    val balances = order.map { owed.getValue(it) }.toMutableList()
    val finished = arrayOfNulls<YearMonth>(order.size)
    var firstPayments = List(order.size) { 0L }
    for (i in 0 until MAX_MONTHS) {
        if (balances.all { it == 0L }) break
        if (i > 0) order.forEachIndexed { d, line -> balances[d] += Math.round(balances[d] * line.debtRate / 10_000.0 / 12) }
        val payments = splitPayments(monthly, minimums.zip(balances))
        if (i == 0) firstPayments = payments
        payments.forEachIndexed { d, paid ->
            if (balances[d] > 0) {
                balances[d] -= paid
                if (balances[d] == 0L) finished[d] = ym.plusMonths(i.toLong())
            }
        }
        // interest is outrunning the payments
        if (balances.any { it > 1_000_000_000_00L }) break
    }
    return Snowball(
        debts = order.mapIndexed { d, line -> SnowballDebt(line, debtRemaining(ym, line.id)!!, firstPayments[d], finished[d]) },
        paidOff = paidOff,
        withoutBalance = withoutBalance,
        monthly = monthly,
        debtFreeBy = if (order.isNotEmpty() && finished.all { it != null }) finished.maxByOrNull { it!! } else null,
    )
}

/**
 * Changes the month's planned payments to the snowball's. What was planned before becomes each
 * debt's minimum if none was set, so the extra can move on again later.
 */
fun Month.withSnowball(snowball: Snowball): Month {
    val paid = snowball.debts.fold(this) { m, debt ->
        m.mapLine(debt.line.id) { it.copy(planned = debt.payment, debtMinimum = it.debtMinimum ?: it.planned) }
    }
    return snowball.paidOff.fold(paid) { m, line -> m.mapLine(line.id) { it.copy(planned = 0) } }
}
