package com.yourfriendowen.budget

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class BankRow(val date: LocalDate, val payee: String, val amount: Long, val key: String)

data class BankFile(val rows: List<BankRow>, val unreadable: Int)

class CsvFormatException(message: String) : Exception(message)

/** Splits CSV text into rows, handling quoted commas, doubled quotes and line breaks inside quotes. */
fun parseCsv(text: String): List<List<String>> {
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    val cell = StringBuilder()
    var quoted = false
    var i = 0
    fun endRow() {
        row.add(cell.toString()); cell.clear()
        if (row.any { it.isNotBlank() }) rows.add(row)
        row = mutableListOf()
    }
    val src = text.removePrefix("\uFEFF")
    while (i < src.length) {
        val c = src[i]
        when {
            quoted && c == '"' && src.getOrNull(i + 1) == '"' -> { cell.append('"'); i++ }
            c == '"' -> quoted = !quoted
            quoted -> cell.append(c)
            c == ',' -> { row.add(cell.toString()); cell.clear() }
            c == '\n' -> endRow()
            c == '\r' -> if (src.getOrNull(i + 1) != '\n') endRow()
            else -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
    return rows
}

private val DATE_COLUMNS = listOf("posting date", "posted date", "post date", "transaction date", "trans. date", "date", "effective date")
private val PAYEE_COLUMNS = listOf("description", "payee", "merchant", "name", "extended description", "details", "memo")
private val ID_COLUMNS = listOf("transaction id", "fitid", "reference number", "reference")
private val DATE_FORMATS = listOf("yyyy-MM-dd", "M/d/yyyy", "M/d/yy", "M-d-yyyy").map(DateTimeFormatter::ofPattern)

/** Reads a bank's exported CSV by its column names, so exports from most banks work unchanged. */
fun parseBankCsv(text: String): BankFile {
    val all = parseCsv(text)
    // some banks put account details above the header row
    val headerAt = all.take(20).indexOfFirst { row ->
        val names = row.map { it.trim().lowercase() }
        names.any { it in DATE_COLUMNS } && names.any { it == "amount" || it == "debit" || it == "withdrawals" }
    }
    if (headerAt < 0) throw CsvFormatException("No date and amount columns found")
    val header = all[headerAt].map { it.trim().lowercase() }
    fun column(names: List<String>) = names.firstNotNullOfOrNull { n -> header.indexOf(n).takeIf { it >= 0 } }

    val dateCol = column(DATE_COLUMNS)!!
    val payeeCol = column(PAYEE_COLUMNS) ?: throw CsvFormatException("No description column found")
    val idCol = column(ID_COLUMNS)
    val amountCol = column(listOf("amount"))
    val debitCol = column(listOf("debit", "withdrawals"))
    val creditCol = column(listOf("credit", "deposits"))
    val typeCol = column(listOf("transaction type", "type"))
    val statusCol = column(listOf("posting status", "status"))

    var unreadable = 0
    val seen = mutableMapOf<String, Int>()
    val rows = all.drop(headerAt + 1).mapNotNull { row ->
        fun cell(i: Int?) = i?.let { row.getOrNull(it) }?.trim().orEmpty()
        if (cell(statusCol).equals("pending", ignoreCase = true)) return@mapNotNull null
        val date = parseDate(cell(dateCol))
        val amount = if (amountCol != null) {
            parseCents(cell(amountCol))?.let {
                if (it > 0 && cell(typeCol).equals("debit", ignoreCase = true)) -it else it
            }
        } else {
            val out = parseCents(cell(debitCol))
            val into = parseCents(cell(creditCol))
            when {
                out != null && out != 0L -> -kotlin.math.abs(out)
                into != null -> kotlin.math.abs(into)
                else -> out
            }
        }
        if (date == null || amount == null) { unreadable++; return@mapNotNull null }
        val description = cell(payeeCol)
        // Two identical purchases on one day are both real, so number the repeats.
        val base = "$date|$amount|" + cell(idCol).ifEmpty { description.lowercase() }
        val count = seen.merge(base, 1, Int::plus)!!
        BankRow(date, cleanPayee(description), amount, if (count == 1) base else "$base|$count")
    }
    return BankFile(rows, unreadable)
}

private fun parseDate(text: String): LocalDate? =
    DATE_FORMATS.firstNotNullOfOrNull { runCatching { LocalDate.parse(text.substringBefore(' '), it) }.getOrNull() }

fun parseCents(text: String): Long? {
    val negative = text.startsWith("(") && text.endsWith(")")
    val digits = text.filter { it.isDigit() || it == '.' || it == '-' }
    val value = digits.toBigDecimalOrNull() ?: return null
    val cents = value.setScale(2, RoundingMode.HALF_UP).multiply(BigDecimal(100)).toLong()
    return if (negative) -kotlin.math.abs(cents) else cents
}

private val PREFIX = Regex("^(#\\S+|\\d+|withdrawal debit|recurring withdr(awal)?|payment to|pos|debit card purchase)\\s+", RegexOption.IGNORE_CASE)
private val SUFFIX = Regex("\\s+(date \\d|card \\d{4}|type:|entry class|merchant cat).*$", RegexOption.IGNORE_CASE)

fun cleanPayee(description: String): String {
    var text = description.replace(Regex("\\s+"), " ").trim()
    repeat(3) { text = text.replace(PREFIX, "") }
    text = text.replace(SUFFIX, "").trim()
    return text.ifEmpty { description.trim() }.ifEmpty { "No description" }.take(48)
}

/** Groups variants of a merchant, such as different store numbers, under one key. */
fun payeeKey(payee: String): String = payee.uppercase()
    .split(' ', '*', '-', '/', '#', ',')
    .filter { word -> word.isNotEmpty() && word.none(Char::isDigit) }
    .take(4).joinToString(" ")
    .ifEmpty { payee.uppercase().trim() }

/** A plain number, such as -1234.50, that a spreadsheet can add up. */
fun csvAmount(cents: Long): String =
    (if (cents < 0) "-" else "") + "${kotlin.math.abs(cents) / 100}." + "${kotlin.math.abs(cents) % 100}".padStart(2, '0')

fun csvCell(text: String): String {
    // A leading = + - @ would run as a formula when the file is opened in a spreadsheet.
    val safe = if (text.firstOrNull() in listOf('=', '+', '-', '@')) "'$text" else text
    return if (safe.any { it in ",\"\n\r" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
}
