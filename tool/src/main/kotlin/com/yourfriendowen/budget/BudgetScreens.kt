package com.yourfriendowen.budget

import android.Manifest
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.rememberPermissionRequestLauncher
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import java.time.LocalDate
import java.time.YearMonth

@InitialScreen
class HomeScreen(activity: SealedLightActivity) : BudgetScreen<Unit>(activity) {
    private var ym by mutableStateOf(YearMonth.now())
    private var showPlanned by mutableStateOf(false)

    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val problem by repo.problem.collectAsState()
        LaunchedEffect(Unit) { App.importFiles(repo) }
        LaunchedEffect(months) { App.syncReminders(lightContext, repo) }
        LaunchedEffect(problem) {
            problem?.let { App.message.value = it; repo.problem.value = null }
        }

        val month = months[ym] ?: Month(ym)
        Page(
            title = "Budget",
            showBack = false,
            bottom = listOf(
                LightBarButton.LightIcon(LightIcons.LIST, onClick = { navigateTo({ TransactionsScreen(it, ym) }) }, contentDescription = "Transactions"),
                LightBarButton.LightIcon(LightIcons.ADD, onClick = { navigateTo({ TransactionScreen(it, null, defaultDate()) }) }, contentDescription = "Add transaction"),
                LightBarButton.LightIcon(LightIcons.ELLIPSES, onClick = { navigateTo({ MenuScreen(it, ym) }) }, contentDescription = "Menu"),
            ),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                LightIcon(LightIcons.BACK, Modifier.lightClickable { ym = ym.minusMonths(1) }, contentDescription = "Previous month")
                LightText(ym.label(), LightTextVariant.Paragraph, Modifier.weight(1f), align = TextAlign.Center)
                LightIcon(LightIcons.ARROW_RIGHT, Modifier.lightClickable { ym = ym.plusMonths(1) }, contentDescription = "Next month")
            }
            if (!month.hasBudget) {
                LightText("No budget for this month yet.", LightTextVariant.Paragraph, Modifier.padding(vertical = 2f.gridUnitsAsDp()))
                val copying = months.values.any { it.ym < ym && it.hasBudget }
                LightText(
                    if (copying) "COPY LAST BUDGET" else "START A BUDGET",
                    LightTextVariant.Button,
                    Modifier.fillMaxWidth().lightClickable { startBudget() }.padding(vertical = 1f.gridUnitsAsDp()),
                )
                return@Page
            }

            val left = month.leftToBudget
            LightText(
                when {
                    left > 0 -> "${formatMoney(left)} left to budget"
                    left < 0 -> "${formatMoney(-left)} over budget"
                    month.plannedIncome == 0L -> "Start with your income"
                    else -> "Everything is budgeted"
                },
                LightTextVariant.Paragraph,
                Modifier.fillMaxWidth().padding(top = 0.75f.gridUnitsAsDp()),
                align = TextAlign.Center,
            )
            if (month.untracked.isNotEmpty()) {
                ItemRow("New transactions", month.untracked.size.toString(), onClick = { navigateTo({ SortScreen(it, ym) }) })
            }
            LightText(
                if (showPlanned) "SHOWING PLANNED" else "SHOWING REMAINING",
                LightTextVariant.Superfine,
                Modifier.fillMaxWidth().lightClickable { showPlanned = !showPlanned }.padding(top = 1f.gridUnitsAsDp()),
                align = TextAlign.End,
                underline = true,
            )
            month.groups.forEach { group ->
                Heading(group.name, "EDIT", onClick = { navigateTo({ GroupScreen(it, ym, group.id) }) })
                group.lines.forEach { line ->
                    val shown = when {
                        showPlanned -> line.planned
                        // For income, what has arrived is more useful than what hasn't.
                        group.isIncome -> month.actual(line.id)
                        else -> months.available(ym, line.id)
                    }
                    val owed = if (line.isDebt) months.debtRemaining(ym, line.id)?.let { "Balance remaining ${formatMoney(it)}" } else null
                    ItemRow(line.name, formatMoney(shown), owed, onClick = { navigateTo({ LineScreen(it, ym, line.id) }) })
                }
            }
            LightText(
                "ADD GROUP",
                LightTextVariant.Detail,
                Modifier.fillMaxWidth().lightClickable {
                    askText("New group") { name ->
                        if (name.isNotEmpty()) repo.update(ym) { it.copy(groups = it.groups + Group(name = name)) }
                    }
                }.padding(vertical = 1.25f.gridUnitsAsDp()),
            )
        }
    }

    private fun startBudget() {
        repo.startBudget(ym)
        val done = repo.months.value.payoffPlan(ym).paidOff.filter { it.planned > 0 }
        if (done.isNotEmpty()) {
            App.message.value = "${done.joinToString(" and ") { it.name }} is paid off!\n\nOpen Debt payoff in the menu to move its ${formatMoney(done.sumOf { it.planned })} to the next debt."
        }
    }

    private fun defaultDate(): LocalDate = LocalDate.now().let { if (YearMonth.from(it) == ym) it else ym.atDay(1) }
}

class GroupScreen(activity: SealedLightActivity, private val ym: YearMonth, private val groupId: String) : BudgetScreen<Unit>(activity) {
    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val month = months[ym]
        val group = month?.groups?.find { it.id == groupId }
        Page(group?.name.orEmpty()) {
            if (month == null || group == null) return@Page
            ItemRow("Rename", onClick = {
                askText("Group name", group.name) { name ->
                    if (name.isNotEmpty()) repo.update(ym) { m -> m.mapGroup(groupId) { it.copy(name = name) } }
                }
            })
            ItemRow("Add a line", onClick = {
                askText("New line") { name ->
                    if (name.isNotEmpty()) repo.update(ym) { m -> m.mapGroup(groupId) { it.copy(lines = it.lines + Line(name = name)) } }
                }
            })
            // Only the moves that would do something, so tapping one always has an effect.
            val place = month.groups.indexOf(group)
            if (place > 0) ItemRow("Move up", onClick = { repo.update(ym) { m -> m.copy(groups = m.groups.movedUp { it.id == groupId }) } })
            if (place < month.groups.lastIndex) ItemRow("Move down", onClick = { repo.update(ym) { m -> m.copy(groups = m.groups.movedDown { it.id == groupId }) } })
            LightText("${place + 1} of ${month.groups.size} on the budget", LightTextVariant.Superfine, lighten = true)
            // The income group is what everything else is budgeted against.
            if (!group.isIncome) {
                ItemRow("Delete group", onClick = {
                    confirm("Delete ${group.name} and its lines? Their transactions will need tracking again.", "DELETE") {
                        repo.update(ym) { it.removeGroup(groupId) }
                        goBack()
                    }
                })
            }
        }
    }
}

class LineScreen(activity: SealedLightActivity, private val ym: YearMonth, private val lineId: String) : BudgetScreen<Unit>(activity) {
    private fun change(edit: (Line) -> Line) = repo.update(ym) { it.mapLine(lineId, edit) }

    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val permission = rememberPermissionRequestLauncher(Manifest.permission.POST_NOTIFICATIONS)
        val month = months[ym]
        val line = month?.line(lineId)
        Page(line?.name.orEmpty()) {
            if (month == null || line == null) return@Page
            val isIncome = month.groupOf(lineId)?.isIncome == true
            ItemRow("Planned", formatMoney(line.planned), onClick = {
                askAmount("Planned", line.planned) { cents -> change { it.copy(planned = cents) } }
            })
            ItemRow(if (isIncome) "Received" else "Spent", formatMoney(month.actual(lineId)))
            if (!isIncome) ItemRow(if (line.isFund) "Fund balance" else "Remaining", formatMoney(months.available(ym, lineId)))

            if (!isIncome && !line.isFund) {
                SwitchRow("This is a debt", line.isDebt) { on ->
                    if (on) askAmount("What you owe now", 0) { owed -> repo.update(ym) { it.withDebtBalance(lineId, owed) } }
                    else change { it.copy(isDebt = false, debtStart = null) }
                }
                if (line.isDebt) {
                    val remaining = months.debtRemaining(ym, lineId)
                    ItemRow("Balance remaining", remaining?.let(::formatMoney) ?: "Add", onClick = {
                        askAmount("What you owe now", remaining ?: 0) { owed -> repo.update(ym) { it.withDebtBalance(lineId, owed) } }
                    })
                    ItemRow("Minimum payment", formatMoney(line.debtMinimum ?: line.planned), onClick = {
                        askAmount("Minimum payment", line.debtMinimum ?: line.planned) { cents -> change { it.copy(debtMinimum = cents) } }
                    })
                    ItemRow("Interest rate", if (line.debtRate > 0) formatPercent(line.debtRate) else "None", onClick = {
                        askAmount("Yearly interest rate", line.debtRate, percent = true) { rate -> change { it.copy(debtRate = rate) } }
                    })
                }
            }
            if (!isIncome && !line.isDebt) {
                SwitchRow("Save up over months", line.isFund) { on -> change { it.copy(isFund = on) } }
                if (line.isFund) {
                    ItemRow("Balance to begin with", formatMoney(line.startBalance), onClick = {
                        askAmount("Balance to begin with", line.startBalance) { cents -> change { it.copy(startBalance = cents) } }
                    })
                    ItemRow("Goal", if (line.goal > 0) formatMoney(line.goal) else "None", onClick = {
                        askAmount("Goal", line.goal) { cents -> change { it.copy(goal = cents) } }
                    })
                    if (line.goal > 0) {
                        val balance = months.available(ym, lineId)
                        val percent = (balance.coerceIn(0, line.goal) * 100 / line.goal)
                        val monthsToGo = if (line.planned > 0 && balance < line.goal) (line.goal - balance + line.planned - 1) / line.planned else 0
                        ItemRow("$percent% there", if (monthsToGo > 0) "$monthsToGo mo. to go" else null)
                    }
                }
            }

            ItemRow(if (isIncome) "Payday" else "Due", month.dueDate(line)?.label() ?: "Not set", onClick = {
                val days = (1..31).map { it.toString() to if (it == 31) "Last day" else it.toString() }
                navigateTo({ PickScreen(it, "Day of the month", listOf("" to (listOf("0" to "Not set") + days))) }) { picked ->
                    val day = picked.toInt().takeIf { it > 0 }
                    change { it.copy(dueDay = day, remind = it.remind && day != null) }
                }
            })
            if (!isIncome && line.dueDay != null) {
                SwitchRow("Remind me the day before", line.remind) { on ->
                    change { it.copy(remind = on) }
                    if (on && !lightContext.notifications.canPostNotifications()) permission?.launch()
                }
            }
            ItemRow("Rename", onClick = {
                askText("Line name", line.name) { name -> if (name.isNotEmpty()) change { it.copy(name = name) } }
            })
            val siblings = month.groupOf(lineId)!!.lines
            val place = siblings.indexOf(line)
            if (place > 0) ItemRow("Move up", onClick = {
                repo.update(ym) { m -> m.mapGroup(m.groupOf(lineId)!!.id) { g -> g.copy(lines = g.lines.movedUp { it.id == lineId }) } }
            })
            if (place < siblings.lastIndex) ItemRow("Move down", onClick = {
                repo.update(ym) { m -> m.mapGroup(m.groupOf(lineId)!!.id) { g -> g.copy(lines = g.lines.movedDown { it.id == lineId }) } }
            })
            if (siblings.size > 1) LightText("${place + 1} of ${siblings.size} in ${month.groupOf(lineId)!!.name}", LightTextVariant.Superfine, lighten = true)
            ItemRow("Delete line", onClick = {
                confirm("Delete ${line.name}? Its transactions will need tracking again.", "DELETE") {
                    repo.update(ym) { it.removeLines(setOf(lineId)) }
                    goBack()
                }
            })

            val txs = month.txs.filter { tx -> tx.splits.any { it.lineId == lineId } }
            if (txs.isNotEmpty()) Heading("Transactions")
            txs.forEach { tx ->
                ItemRow(tx.payee, formatMoney(tx.splits.filter { it.lineId == lineId }.sumOf { it.amount }), tx.date.label(), onClick = {
                    navigateTo({ TransactionScreen(it, tx, tx.date) })
                })
            }
        }
    }
}
