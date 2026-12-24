package com.yourfriendowen.budget

import java.net.URLEncoder

/** The longest week link: a coarse code that scans quickly. */
const val MAX_WEEK_LINK = 600

/** The longest plan link. Its code is much finer, but a whole month has to fit in one. */
const val MAX_PLAN_LINK = 2400

/** Characters a mailto link can hold as they are, which keeps codes small. */
private val PLAIN = mapOf("%24" to "$", "%28" to "(", "%29" to ")", "%2C" to ",", "%3A" to ":", "%27" to "'", "%21" to "!", "%2F" to "/")

/**
 * An email draft, because phone cameras open those in full while many only offer to search the
 * web for plain text.
 */
fun emailLink(subject: String, text: String): String {
    fun encode(part: String) = PLAIN.entries.fold(URLEncoder.encode(part, "UTF-8").replace("+", "%20")) { s, (code, char) -> s.replace(code, char) }
    return "mailto:?subject=${encode(subject)}&body=${encode(text)}"
}

/** A month's plan to show someone else. Has what is planned, never what was spent. */
class MonthPlan(private val month: Month, months: Months = mapOf(month.ym to month)) {
    val title = "Budget plan, ${month.ym.label()}"

    private val blocks: List<String> = buildList {
        add(
            listOf(
                "Income ${money(month.plannedIncome)}",
                "Spending and saving ${money(month.plannedSpending)}",
                if (month.leftToBudget < 0) "Over budget ${money(-month.leftToBudget)}" else "Left to budget ${money(month.leftToBudget)}",
            ).joinToString("\n"),
        )
        month.groups.forEach { group ->
            val lines = group.lines.filter { it.planned != 0L }.map { line ->
                val date = month.dueDate(line)?.let { " (${it.label()})" }.orEmpty()
                val owed = if (line.isDebt) months.debtRemaining(month.ym, line.id)?.let { " (balance remaining ${money(it)})" }.orEmpty() else ""
                "${line.name} ${money(line.planned)}$date$owed"
            }
            if (lines.isNotEmpty()) add((listOf(group.name.uppercase()) + lines).joinToString("\n"))
        }
    }

    val text: String = blocks.joinToString("\n\n")

    /**
     * The whole plan as one email draft, the same as [text] but for blank lines. Null if it is too
     * long for a code a phone could scan: a plan with something missing would be misleading.
     */
    fun emailLink(): String? = emailLink(title, blocks.joinToString("\n")).takeIf { it.length <= MAX_PLAN_LINK }

    private fun money(cents: Long) = formatMoney(cents).removeSuffix(".00")
}
