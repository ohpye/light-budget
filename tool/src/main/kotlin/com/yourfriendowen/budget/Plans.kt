package com.yourfriendowen.budget

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** One payday and the bills it has to cover before the next one. */
data class PaycheckPlan(val title: String, val date: LocalDate?, val income: Long, val bills: List<Line>) {
    val left: Long get() = income - bills.sumOf { it.planned }
}

data class PaycheckSummary(val paychecks: List<PaycheckPlan>, val undatedSpending: Long)

/** Puts each dated bill under the last payday on or before its due date. */
fun paycheckSummary(month: Month): PaycheckSummary {
    val paydays = month.groups.filter { it.isIncome }.flatMap { it.lines }
        .filter { it.dueDay != null }.groupBy { month.dueDate(it)!! }.toSortedMap()
    val spending = month.groups.filterNot { it.isIncome }.flatMap { it.lines }.filter { it.planned > 0 }
    val dated = spending.filter { it.dueDay != null }.sortedBy { month.dueDate(it) }
    val byPayday = dated.groupBy { bill -> paydays.keys.lastOrNull { it <= month.dueDate(bill)!! } }
    val plans = buildList {
        byPayday[null]?.let { add(PaycheckPlan("Before the first payday", null, 0, it)) }
        paydays.forEach { (date, incomes) ->
            add(PaycheckPlan(incomes.joinToString(" + ") { it.name }, date, incomes.sumOf { it.planned }, byPayday[date].orEmpty()))
        }
    }
    return PaycheckSummary(plans, spending.filter { it.dueDay == null }.sumOf { it.planned })
}

data class Reminder(val id: String, val at: LocalDateTime, val title: String, val text: String)

const val REMINDER_PREFIX = "bill:"

/** Reminders for this month and next: 9am the day before a bill is due, unless it is already paid. */
fun upcomingReminders(months: Months, now: LocalDateTime): List<Reminder> {
    val current = YearMonth.from(now)
    return listOf(current, current.plusMonths(1)).flatMap { ym ->
        // Next month may not be planned yet, but its bills still come due.
        val budget = months.budgetOrDraft(ym)
        budget.groups.filterNot { it.isIncome }.flatMap { it.lines }
            .filter { it.remind && it.dueDay != null }
            .filterNot { it.planned > 0 && budget.actual(it.id) >= it.planned }
            .map { line ->
                val due = budget.dueDate(line)!!
                Reminder("$REMINDER_PREFIX$ym:${line.id}", due.minusDays(1).atTime(9, 0), "${line.name} is due tomorrow", formatMoney(line.planned))
            }
    }.filter { it.at > now }
}

data class MonthTotals(val ym: YearMonth, val received: Long, val spent: Long)

fun monthlyTotals(months: Months, through: YearMonth, count: Int = 6): List<MonthTotals> =
    (count - 1L downTo 0L).map(through::minusMonths).mapNotNull { months[it] }
        .filter { it.hasBudget }.map { MonthTotals(it.ym, it.totalReceived, it.totalSpent) }
