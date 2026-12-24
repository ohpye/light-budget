package com.yourfriendowen.budget

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.time.YearMonth

class DebtScreen(activity: SealedLightActivity, private val ym: YearMonth) : BudgetScreen<Unit>(activity) {
    private fun addDebt(month: Month) {
        val sections = month.groups.filterNot { it.isIncome }
            .map { g -> g.name to g.lines.filterNot { it.isDebt }.map { it.id to it.name } }
            .filter { it.second.isNotEmpty() }
        navigateTo({ PickScreen(it, "Which line?", sections) }) { id ->
            askAmount("What you owe now", 0) { owed -> repo.update(ym) { it.withDebtBalance(id, owed) } }
        }
    }

    private fun open(line: Line) = navigateTo({ LineScreen(it, ym, line.id) })

    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val month = months[ym]?.takeIf { it.hasBudget }
        val snowball = months.snowball(ym)
        Page(
            "Debt snowball",
            bottom = if (!snowball.changesPlan) emptyList() else listOf(LightBarButton.Text("USE THESE PAYMENTS") {
                confirm("Change what ${ym.label()} plans for each debt to the snowball's payments? Together they come to ${formatMoney(snowball.debts.sumOf { it.payment })}.", "CHANGE") {
                    repo.update(ym) { it.withSnowball(repo.months.value.snowball(ym)) }
                }
            }),
        ) {
            if (month == null) {
                LightText("Start a budget for ${ym.label()} first.", LightTextVariant.Paragraph)
                return@Page
            }
            if (snowball.debts.isNotEmpty()) {
                LightText(formatMoney(snowball.totalRemaining), LightTextVariant.Subtitle, Modifier.fillMaxWidth(), align = TextAlign.Center, maxLines = 1)
                LightText(
                    snowball.debtFreeBy?.let { "to go. Debt-free ${it.label()}" } ?: "to go. These payments don't cover the interest.",
                    LightTextVariant.Detail, Modifier.fillMaxWidth(), align = TextAlign.Center, lighten = true,
                )
                Heading("Smallest first", "Left")
                snowball.debts.forEach { debt ->
                    val focus = if (debt === snowball.focus) "FOCUS · " else ""
                    val status = when {
                        debt.remaining == 0L -> "Paid off!"
                        else -> "${focus}Pay ${formatMoney(debt.payment)}" + (debt.paidOffBy?.let { " · done ${it.shortLabel()}" } ?: "")
                    }
                    ItemRow(debt.line.name, formatMoney(debt.remaining), status, onClick = { open(debt.line) })
                }
                ItemRow("Each month", formatMoney(snowball.monthly), "When a debt is done, its payment moves to the next one.")
            } else if (snowball.paidOff.isEmpty()) {
                LightText(
                    "Add each debt and what you owe. Budget lines them up smallest first, and each payment you track brings the balance down.",
                    LightTextVariant.Paragraph,
                )
            }
            if (snowball.withoutBalance.isNotEmpty()) {
                Heading("Needs a balance")
                snowball.withoutBalance.forEach { line -> ItemRow(line.name, onClick = { open(line) }) }
            }
            if (snowball.paidOff.isNotEmpty()) {
                Heading("Paid off")
                snowball.paidOff.forEach { line -> ItemRow(line.name, onClick = { open(line) }) }
            }
            ItemRow("Add a debt", onClick = { addDebt(month) })
            if (snowball.debts.isNotEmpty()) {
                LightText(
                    "Dates count interest only for debts with a rate. Update a balance any time to match your statement.",
                    LightTextVariant.Superfine, Modifier.padding(vertical = 0.75f.gridUnitsAsDp()), lighten = true,
                )
            }
        }
    }
}
