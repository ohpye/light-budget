package com.yourfriendowen.budget

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightProgressBar
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.time.LocalDate
import java.time.YearMonth
import kotlinx.coroutines.launch

class MenuScreen(activity: SealedLightActivity, private val ym: YearMonth) : BudgetScreen<Unit>(activity) {
    @Composable
    override fun Content() {
        val scope = rememberCoroutineScope()
        Page("Menu") {
            ItemRow("Paycheck plan", onClick = { navigateTo({ PaycheckScreen(it, ym) }) })
            ItemRow("Debt snowball", onClick = { navigateTo({ DebtScreen(it, ym) }) })
            ItemRow("Funds", onClick = { navigateTo({ FundsScreen(it, ym) }) })
            ItemRow("Reports", onClick = { navigateTo({ ReportScreen(it, ym) }) })
            ItemRow("Share a week", onClick = { navigateTo({ ShareScreen(it) }) })
            ItemRow("Share a month's plan", onClick = { navigateTo({ SharePlanScreen(it, ym) }) })
            ItemRow("PIN lock", onClick = { navigateTo({ PinSettingsScreen(it) }) })
            ItemRow("Import bank file", onClick = { scope.launch { App.importFiles(repo, sayIfNone = true) } })
            ItemRow("Export transactions", onClick = {
                val name = repo.export(LocalDate.now())
                App.message.value = "Saved $name.\n\nDownload it on your computer: Tool Manager, Budget, Exports."
            })
        }
    }
}

class PaycheckScreen(activity: SealedLightActivity, private val ym: YearMonth) : BudgetScreen<Unit>(activity) {
    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val month = months[ym] ?: Month(ym)
        val summary = paycheckSummary(month)
        Page("Paycheck plan") {
            if (summary.paychecks.isEmpty()) {
                LightText("Set a payday on your income lines and due dates on your bills to see what each paycheck covers.", LightTextVariant.Paragraph)
            }
            summary.paychecks.forEach { plan ->
                Heading(listOfNotNull(plan.date?.label(), plan.title).joinToString(" · "), if (plan.date != null) formatMoney(plan.income) else null)
                plan.bills.forEach { ItemRow(it.name, formatMoney(it.planned), "Due ${month.dueDate(it)!!.label()}") }
                ItemRow(if (plan.date == null) "Needed from last month" else if (plan.left < 0) "Short by" else "Left", formatMoney(kotlin.math.abs(plan.left)))
            }
            if (summary.undatedSpending > 0) {
                Heading("No due date")
                ItemRow("Everything else you planned", formatMoney(summary.undatedSpending))
            }
        }
    }
}

class FundsScreen(activity: SealedLightActivity, private val ym: YearMonth) : BudgetScreen<Unit>(activity) {
    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val funds = (months[ym] ?: Month(ym)).lines.filter { it.isFund }
        Page("Funds") {
            if (funds.isEmpty()) LightText("Turn on “Save up over months” on any budget line to make it a fund.", LightTextVariant.Paragraph)
            funds.forEach { fund ->
                val balance = months.available(ym, fund.id)
                ItemRow(fund.name, formatMoney(balance), if (fund.goal > 0) "Goal ${formatMoney(fund.goal)}" else null, onClick = {
                    navigateTo({ LineScreen(it, ym, fund.id) })
                })
                if (fund.goal > 0) LightProgressBar(LightThemeTokens.colors, balance.toFloat() / fund.goal)
            }
        }
    }
}

class ReportScreen(activity: SealedLightActivity, private val ym: YearMonth) : BudgetScreen<Unit>(activity) {
    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val month = months[ym] ?: Month(ym)
        Page("Reports") {
            Heading(ym.label())
            ItemRow("Received", formatMoney(month.totalReceived), "Planned ${formatMoney(month.plannedIncome)}")
            ItemRow("Spent", formatMoney(month.totalSpent), "Planned ${formatMoney(month.plannedSpending)}")
            if (month.untracked.isNotEmpty()) {
                LightText("${month.untracked.size} transactions aren't tracked yet, so they aren't counted.", LightTextVariant.Superfine, Modifier.padding(top = 0.5f.gridUnitsAsDp()), lighten = true)
            }

            val spent = month.totalSpent
            val groups = month.groups.filterNot { it.isIncome }.map { it to month.actual(it) }.filter { it.second > 0 }.sortedByDescending { it.second }
            if (groups.isNotEmpty()) Heading("Where it went")
            groups.forEach { (group, amount) ->
                ItemRow(group.name, formatMoney(amount), if (spent > 0) "${amount * 100 / spent}% of spending" else null)
                if (spent > 0) LightProgressBar(LightThemeTokens.colors, amount.toFloat() / spent)
            }

            Heading("Last six months")
            monthlyTotals(months, ym).reversed().forEach { t ->
                ItemRow(t.ym.label(), formatMoney(t.received - t.spent), "In ${formatMoney(t.received)} · Out ${formatMoney(t.spent)}")
            }
        }
    }
}
