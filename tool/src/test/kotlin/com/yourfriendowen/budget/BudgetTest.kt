package com.yourfriendowen.budget

import java.time.LocalDate
import java.time.YearMonth
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MemoryFiles : FileStore {
    val files = sortedMapOf<String, String>()
    override fun list(dir: String) = files.keys.filter { it.startsWith("$dir/") }.map { it.removePrefix("$dir/") }
    override fun read(path: String) = files[path]
    override fun write(path: String, text: String) { files[path] = text }
    override fun delete(path: String) { files.remove(path) }
}

class BudgetTest {
    private val nov = YearMonth.of(2026, 11)
    private val dec = YearMonth.of(2026, 12)
    private val pay = Line("pay", "Pay", planned = 2000_00, dueDay = 15)
    private val pay2 = Line("pay2", "Pay 2", planned = 1000_00, dueDay = 31)
    private val food = Line("food", "Food", planned = 500_00)
    private val rent = Line("rent", "Rent", planned = 1200_00, dueDay = 1, remind = true)
    private val power = Line("power", "Power", planned = 100_00, dueDay = 20, remind = true)
    private val car = Line("car", "Car fund", planned = 100_00, isFund = true, startBalance = 50_00)
    private val groups = listOf(
        Group("in", "Income", true, listOf(pay, pay2)),
        Group("out", "Living", lines = listOf(food, rent, power, car)),
    )
    private val files = MemoryFiles()

    private fun repo(vararg months: YearMonth = arrayOf(dec)) = BudgetRepo(files).also { r ->
        months.forEach { ym -> r.update(ym) { it.copy(groups = groups) } }
    }

    private fun tx(date: String, amount: Long, line: String? = null, payee: String = "Shop", id: String = newId()) =
        Tx(id, LocalDate.parse(date), payee, amount, listOfNotNull(line?.let { Split(it, amount) }))

    private fun bank(vararg rows: String) {
        files.write("imports/bank.csv", (listOf("Date,Description,Amount") + rows).joinToString("\n"))
    }

    @Test fun zeroBasedTotals() {
        val m = repo().month(dec)
        assertEquals(3000_00, m.plannedIncome)
        assertEquals(1100_00, m.leftToBudget)
    }

    @Test fun spendingAndRefunds() {
        val r = repo()
        r.saveTx(tx("2026-12-02", -80_25, "food"))
        r.saveTx(tx("2026-12-03", 10_25, "food"))
        r.saveTx(tx("2026-12-15", 2000_00, "pay"))
        assertEquals(70_00, r.month(dec).actual("food"))
        assertEquals(430_00, r.months.value.available(dec, "food"))
        assertEquals(2000_00, r.month(dec).totalReceived)
    }

    @Test fun splitMustAddUp() {
        val r = repo()
        val t = tx("2026-12-02", -100_00).copy(splits = listOf(Split("food", -60_00), Split("car", -40_00)))
        r.saveTx(t)
        assertEquals(60_00, r.month(dec).actual("food"))
        assertEquals(40_00, r.month(dec).actual("car"))
        assertFailsWith<IllegalArgumentException> { r.saveTx(t.copy(amount = -99_00)) }
    }

    @Test fun fundsCarryForwardButOtherLinesDoNot() {
        val r = repo(nov)
        r.saveTx(tx("2026-11-10", -30_00, "car"))
        r.saveTx(tx("2026-11-10", -100_00, "food"))
        r.startBudget(dec)
        assertEquals(0, r.month(dec).line("car")!!.startBalance)
        assertEquals(120_00, r.months.value.available(nov, "car"))
        assertEquals(220_00, r.months.value.available(dec, "car"))
        assertEquals(500_00, r.months.value.available(dec, "food"))
        assertTrue(r.month(dec).txs.isEmpty())
    }

    @Test fun firstBudgetUsesStarterAndNextCopies() {
        val r = BudgetRepo(files)
        r.startBudget(nov)
        assertTrue(r.month(nov).groups.first().isIncome)
        r.startBudget(dec)
        assertEquals(r.month(nov).groups, r.month(dec).groups)
    }

    @Test fun changingDateMovesMonth() {
        val r = repo(nov, dec)
        val t = tx("2026-11-30", -5_00, "food")
        r.saveTx(t)
        r.saveTx(t.copy(date = LocalDate.parse("2026-12-01")))
        assertTrue(r.month(nov).txs.isEmpty())
        assertEquals(5_00, r.month(dec).actual("food"))
    }

    @Test fun deletingALineKeepsItsTransactions() {
        val r = repo()
        r.saveTx(tx("2026-12-02", -5_00, "food"))
        r.update(dec) { it.removeLines(setOf("food")) }
        assertEquals(1, r.month(dec).untracked.size)
    }

    @Test fun savedDataReadsBackTheSame() {
        val r = repo()
        r.saveTx(tx("2026-12-02", -5_00, "food", "Joe's \"Café\"").copy(note = "a\nb", importKey = "k"))
        r.update(dec) { it.copy(ignoredKeys = setOf("x")) }
        assertEquals(r.months.value, BudgetRepo(files).months.value)
    }

    @Test fun damagedFileIsKeptAndReported() {
        files.write("budget/2026-12.json", "{ nope")
        val r = BudgetRepo(files)
        assertNotNull(r.problem.value)
        assertEquals("{ nope", files.read("budget/2026-12.json.unreadable"))
        assertTrue(BudgetRepo(files).months.value.isEmpty())
    }

    @Test fun importTwiceAddsNothing() {
        val r = repo()
        bank("12/02/2026,ALDI 41,-20.00", "12/02/2026,ALDI 41,-20.00", "10/01/2026,OLD,-1.00", "bad,row,x")
        val first = r.importWaitingFiles()!!
        assertEquals(listOf(2, 0, 0, 1, 1), listOf(first.added, first.matched, first.duplicates, first.noBudget, first.unreadable))
        assertNull(r.importWaitingFiles())
        bank("12/02/2026,ALDI 41,-20.00", "12/02/2026,ALDI 41,-20.00")
        assertEquals(2, r.importWaitingFiles()!!.duplicates)
        assertEquals(2, r.month(dec).txs.size)
    }

    @Test fun importMatchesHandEnteredTransaction() {
        val r = repo()
        r.saveTx(tx("2026-12-01", -20_00, "food", "Groceries"))
        bank("12/03/2026,ALDI,-20.00", "12/03/2026,ALDI,-20.00")
        val s = r.importWaitingFiles()!!
        assertEquals(1, s.matched); assertEquals(1, s.added)
        assertEquals(20_00, r.month(dec).actual("food"))
    }

    @Test fun deletedBankRowStaysDeleted() {
        val r = repo()
        bank("12/03/2026,ALDI,-20.00")
        r.importWaitingFiles()
        r.deleteTx(r.month(dec).txs.single())
        bank("12/03/2026,ALDI,-20.00")
        assertEquals(1, r.importWaitingFiles()!!.duplicates)
        assertTrue(r.month(dec).txs.isEmpty())
    }

    @Test fun badFileIsExplained() {
        val r = repo()
        files.write("imports/a.csv", "hello\nworld")
        assertTrue("No date" in r.importWaitingFiles()!!.message())
    }

    @Test fun suggestsLastLineForMerchant() {
        val r = repo()
        r.saveTx(tx("2026-12-02", -20_00, "food", "QT 637 INSIDE"))
        r.saveTx(tx("2026-12-05", -30_00, payee = "QT 658 INSIDE", id = "new"))
        assertEquals("food", r.suggestLine(r.month(dec).untracked.single())?.id)
        assertEquals(1, r.acceptSuggestions(dec))
        assertEquals(50_00, r.month(dec).actual("food"))
    }

    @Test fun csvFormats() {
        assertEquals(listOf(listOf("a,b", "c\"d", "")), parseCsv("\"a,b\",\"c\"\"d\",\n"))
        assertEquals(-1234_50, parseCents("($1,234.50)"))
        assertEquals(500_00, parseCents("500.00000"))
        assertNull(parseCents(""))
        val twoColumns = parseBankCsv("Account 1\nDate,Description,Debit,Credit\n2026-12-01,A,5.00,\n2026-12-01,B,,7.00")
        assertEquals(listOf(-5_00L, 7_00L), twoColumns.rows.map { it.amount })
        assertEquals("'=SUM(A1)", csvCell("=SUM(A1)"))
    }

    @Test fun paychecksCoverBillsUntilNextPayday() {
        val s = paycheckSummary(Month(dec, groups))
        assertEquals(listOf(null, "2026-12-15", "2026-12-31"), s.paychecks.map { it.date?.toString() })
        assertEquals(listOf("rent"), s.paychecks[0].bills.map { it.id })
        assertEquals(1900_00, s.paychecks[1].left)
        assertEquals(600_00, s.undatedSpending)
    }

    @Test fun remindersSkipPaidAndPastBills() {
        val r = repo()
        val now = LocalDate.parse("2026-12-10").atStartOfDay()
        fun ids() = upcomingReminders(r.months.value, now).map { it.id }
        assertEquals(listOf("bill:2026-12:power", "bill:2027-01:rent", "bill:2027-01:power"), ids())
        assertEquals("2026-12-31T09:00", upcomingReminders(r.months.value, now)[1].at.toString())
        r.saveTx(tx("2026-12-09", -100_00, "power"))
        assertEquals(listOf("bill:2027-01:rent", "bill:2027-01:power"), ids())
    }

    @Test fun shortMonthsUseTheirLastDay() {
        val feb = Month(YearMonth.of(2027, 2), groups)
        assertEquals(LocalDate.parse("2027-02-28"), feb.dueDate(pay2))
    }

    @Test fun exportListsEverySplit() {
        val r = repo()
        r.saveTx(tx("2026-12-02", -100_05, payee = "Shop, Inc").copy(splits = listOf(Split("food", -60_00), Split("car", -40_05))))
        val text = files.read("exports/" + r.export(LocalDate.parse("2026-12-24")))!!
        assertTrue("2026-12-02,\"Shop, Inc\",-60.00,Living,Food," in text)
        assertTrue("-40.05,Living,Car fund," in text)
    }

    @Test fun weekAcrossTwoMonths() {
        val r = repo(nov, dec)
        r.saveTx(tx("2026-11-28", -9_00, "food")) // Saturday before
        r.saveTx(tx("2026-11-30", -20_00, "food"))
        r.saveTx(tx("2026-12-02", -30_00, "food", "Secret Shop"))
        r.saveTx(tx("2026-12-06", -40_00, "food")) // Sunday after
        r.saveTx(tx("2026-12-04", 2000_00, "pay"))
        r.saveTx(tx("2026-12-04", -1_00))
        val start = weekStart(LocalDate.parse("2026-12-02"))
        assertEquals("2026-11-29", start.toString())
        val s = weekSummary(r.months.value, start, LocalDate.parse("2026-12-24"))
        assertEquals(listOf(WeekLine("Food", 50_00, 470_00)), s.lines)
        assertEquals(2000_00L, s.received)
        assertEquals(1, s.untracked)
        assertTrue("Secret" !in s.text())
        r.exportWeek(s)
        assertTrue("Food $50.00 ($470.00 left)" in files.read("exports/week-2026-11-29.txt")!!)
    }

    @Test fun weekListsUnpaidBillsComingUp() {
        val r = repo()
        fun bills() = weekSummary(r.months.value, LocalDate.parse("2026-12-13"), LocalDate.parse("2026-12-15")).bills
        assertEquals(listOf(UpcomingBill(LocalDate.parse("2026-12-20"), "Power", 100_00)), bills())
        r.saveTx(tx("2026-12-14", -100_00, "power"))
        assertTrue(bills().isEmpty())
        // January isn't set up yet, but its rent still shows
        val last = weekSummary(r.months.value, LocalDate.parse("2026-12-20"), LocalDate.parse("2026-12-24"))
        assertEquals(listOf("2027-01-01"), last.bills.filter { it.name == "Rent" }.map { it.due.toString() })
    }

    @Test fun busyWeekStillFitsInACode() {
        val lines = (1..60).map { WeekLine("A fairly long line name & more $it", it * 100L, -5_00) }
        val bills = (1..30).map { UpcomingBill(LocalDate.parse("2026-12-27"), "Bill number $it", 100) }
        val s = WeekSummary(LocalDate.parse("2026-12-20"), 0, lines, 0, bills)
        val link = s.emailLink()
        assertTrue(link.length <= MAX_WEEK_LINK)
        assertTrue(link.startsWith("mailto:?subject=Budget,%20Dec%2020%20to%20Dec%2026&body="))
        assertTrue("more%20$" in link && "+" !in link && "%0A" in link)
    }

    @Test fun planExportHasPlansButNoSpending() {
        val r = repo()
        r.saveTx(tx("2026-12-02", -77_77, "food", "Secret Shop"))
        r.update(dec) { m -> m.mapLine("food") { it.copy(name = "Food, home") }.mapLine("car") { it.copy(goal = 900_00) } }
        val rows = parseCsv(files.read("exports/" + r.exportPlan(dec))!!)
        assertTrue(listOf("Income", "Pay", "2000.00", "2026-12-15", "", "") in rows)
        assertTrue(listOf("Living", "Food, home", "500.00", "", "", "") in rows)
        assertTrue(listOf("Living", "Car fund", "100.00", "", "900.00", "") in rows)
        assertTrue(listOf("Total", "Left to budget", "1100.00", "", "", "") in rows)
        assertTrue(rows.flatten().none { "Secret" in it || "77.77" in it })
    }

    @Test fun pinLock() {
        val file = java.io.File.createTempFile("pin", "").also { it.delete() }
        var now = 1_000_000L
        fun lock() = PinLock(file) { now } // a new one each time, like restarting the phone
        assertTrue(!lock().isSet)
        assertFailsWith<IllegalArgumentException> { lock().set("123") }
        lock().set("0420")
        assertTrue(lock().isSet && "0420" !in file.readText())
        assertEquals<PinLock.Result>(PinLock.Result.Correct, lock().check("0420"))
        repeat(4) { assertEquals<PinLock.Result>(PinLock.Result.Wrong, lock().check("420")) }
        assertEquals<PinLock.Result>(PinLock.Result.Wait(30), lock().check("9999"))
        assertEquals<PinLock.Result>(PinLock.Result.Wait(30), lock().check("0420")) // even the right one waits
        now += 30_000
        assertEquals<PinLock.Result>(PinLock.Result.Wait(60), lock().check("9999"))
        now += 60_000
        assertEquals<PinLock.Result>(PinLock.Result.Correct, lock().check("0420"))
        assertEquals<PinLock.Result>(PinLock.Result.Wrong, lock().check("9999")) // tries start over
        lock().clear()
        assertTrue(!lock().isSet)
    }

    private fun body(link: String) = java.net.URLDecoder.decode(link.substringAfter("&body="), "UTF-8")

    private fun bigPlan(groupCount: Int) = MonthPlan(Month(dec, groups + (1..groupCount).map { g ->
        Group(name = "Group $g", lines = (1..5).map { Line(name = "Line $g-$it", planned = 100_05L * it, dueDay = it) } + Line(name = "Empty $g"))
    }))

    @Test fun sharedPlanIsNeverShortened() {
        val small = MonthPlan(repo().month(dec))
        assertTrue("Income $3,000\n" in small.text && "Pay $2,000 (Dec 15)" in small.text)
        for (size in listOf(0, 3, 6, 9)) {
            val plan = bigPlan(size)
            assertEquals(plan.text.replace("\n\n", "\n"), body(plan.emailLink()!!))
        }
        assertTrue("$500.25 (Dec 5)" in body(bigPlan(9).emailLink()!!))
        assertTrue("Empty" !in bigPlan(9).text)
        // rather than leave something out, a plan no code could hold isn't shared this way
        assertNull(bigPlan(40).emailLink())
    }

    /** Plays Gmail for one connection. Returns what it was sent, one line at a time. */
    private fun fakeGmail(settings: MailSettings, text: String, authReply: String = "235 ok", hangUpAfterData: Boolean = false): Pair<List<String>, String?> {
        val heard = java.util.Collections.synchronizedList(mutableListOf<String>())
        java.net.ServerSocket(0, 1, java.net.InetAddress.getLoopbackAddress()).use { server ->
            val thread = kotlin.concurrent.thread {
                server.accept().use { s ->
                    val input = s.getInputStream().bufferedReader()
                    fun say(line: String) = s.getOutputStream().write("$line\r\n".toByteArray())
                    say("220 hello")
                    while (true) {
                        val line = input.readLine() ?: break
                        heard += line
                        when {
                            line.startsWith("EHLO") -> { say("250-fake"); say("250-SIZE 100"); say("250 AUTH PLAIN") }
                            line.startsWith("AUTH") -> say(authReply)
                            line == "DATA" -> {
                                say("354 go")
                                while (true) { val l = input.readLine() ?: break; heard += l; if (l == ".") break }
                                if (hangUpAfterData) return@use
                                say("250 sent")
                            }
                            line == "QUIT" -> { say("221 bye"); break }
                            else -> say("250 ok")
                        }
                    }
                }
            }
            val problem = try {
                sendMail(settings, "Budget plan, January 2027", text) { java.net.Socket(server.inetAddress, server.localPort) }
                null
            } catch (e: MailException) { e.message }
            thread.join(5000)
            return heard.toList() to problem
        }
    }

    private val mail = MailSettings("me@gmail.com", "abcdabcdabcdabcd", "you@example.com")

    @Test fun mailSendsTheWholeText() {
        val text = "Income $3,000\n.\nCafé " + "x".repeat(3000)
        val (heard, problem) = fakeGmail(mail, text)
        assertNull(problem)
        assertTrue("MAIL FROM:<me@gmail.com>" in heard && "RCPT TO:<you@example.com>" in heard)
        assertEquals("\u0000me@gmail.com\u0000abcdabcdabcdabcd", String(java.util.Base64.getDecoder().decode(heard.first { it.startsWith("AUTH") }.removePrefix("AUTH PLAIN "))))
        val body = heard.dropWhile { it.isNotEmpty() }.drop(1).takeWhile { it != "." }.joinToString("")
        assertEquals(text, String(java.util.Base64.getDecoder().decode(body)).replace("\r\n", "\n"))
        assertTrue(heard.last() == "QUIT")
    }

    @Test fun mailProblemsAreExplained() {
        val (heard, refused) = fakeGmail(mail, "hi", authReply = "535 no")
        assertTrue("app password" in refused!! && "DATA" !in heard)
        assertTrue("may or may not" in fakeGmail(mail, "hi", hangUpAfterData = true).second!!)
        val offline = try { sendMail(mail, "s", "t") { throw java.net.UnknownHostException() }; "" } catch (e: MailException) { e.message!! }
        assertTrue("No connection" in offline)
    }

    @Test fun mailAddressesAndPasswordsAreChecked() {
        assertTrue(isEmailAddress("a.b+c@mail.example.co"))
        for (bad in listOf("", "me", "me@x", "a@b.com>\r\nRCPT TO:<c@d.com", "a b@c.com", "a@b.com\n")) assertTrue(!isEmailAddress(bad))
        assertFailsWith<IllegalArgumentException> { sendMail(mail.copy(to = "a@b.com\r\nDATA"), "s", "t") { throw AssertionError() } }
        assertEquals("abcdefghijklmnop", cleanAppPassword("abcd efgh ijkl mnop "))
        assertNull(cleanAppPassword("my real password"))
    }

    private fun debtRepo(vararg months: YearMonth): BudgetRepo {
        val lines = listOf(
            Line("big", "Big", planned = 100_00, isDebt = true, debtStart = 1000_00),
            Line("small", "Small", planned = 50_00, isDebt = true, debtStart = 120_00),
            Line("mid", "Mid", planned = 80_00, isDebt = true, debtStart = 300_00),
            Line("new", "New", planned = 10_00, isDebt = true),
        )
        return BudgetRepo(files).also { r -> r.update(months.first()) { it.copy(groups = listOf(Group("d", "Debt", lines = lines))) } }
    }

    @Test fun debtBalanceGoesDownAcrossMonths() {
        val r = debtRepo(nov)
        r.saveTx(tx("2026-11-05", -50_00, "small"))
        r.startBudget(dec)
        assertNull(r.month(dec).line("small")!!.debtStart)
        assertEquals(70_00L, r.months.value.debtRemaining(nov, "small"))
        assertEquals(70_00L, r.months.value.debtRemaining(dec, "small"))
        r.saveTx(tx("2026-12-05", -30_00, "small"))
        assertEquals(40_00L, r.months.value.debtRemaining(dec, "small"))
        assertEquals(70_00L, r.months.value.debtRemaining(nov, "small"))
        // a statement says otherwise; this month's payment isn't taken off a second time
        r.update(dec) { it.withDebtBalance("small", 45_00) }
        assertEquals(45_00L, r.months.value.debtRemaining(dec, "small"))
        r.saveTx(tx("2026-12-20", -100_00, "small"))
        assertEquals(0L, r.months.value.debtRemaining(dec, "small"))
        assertNull(r.months.value.debtRemaining(dec, "new"))
        assertEquals(r.months.value, BudgetRepo(files).months.value)
    }

    @Test fun payoffRollsPaymentsToTheNextDebt() {
        val r = debtRepo(nov)
        val s = r.months.value.payoffPlan(nov)
        assertEquals(listOf("small", "mid", "big"), s.debts.map { it.line.id })
        assertEquals(listOf("new"), s.withoutBalance.map { it.id })
        assertEquals(230_00L, s.monthly)
        assertEquals(1420_00L, s.totalRemaining)
        assertTrue(!s.changesPlan) // nothing above the minimums yet
        // 120 at 50 a month is done in the third, with 30 left over for the next debt
        assertEquals(YearMonth.of(2027, 1), s.debts[0].paidOffBy)
        // by hand: mid owes 60 after January less the 30, so it finishes in February
        assertEquals(YearMonth.of(2027, 2), s.debts[1].paidOffBy)
        // 1420 in all at 230 a month is seven months
        assertEquals(YearMonth.of(2027, 5), s.debtFreeBy)

        r.saveTx(tx("2026-11-05", -120_00, "small"))
        assertEquals(listOf("small", "mid", "big"), r.months.value.payoffPlan(nov).debts.map { it.line.id })
        assertEquals("mid", r.months.value.payoffPlan(nov).focus!!.line.id)
        // paying more than is owed counts as finishing it, not as a bigger debt
        r.saveTx(tx("2026-11-06", -10_00, "small"))
        assertEquals(listOf(50_00L, 80_00L, 100_00L), r.months.value.payoffPlan(nov).debts.map { it.payment })
        r.startBudget(dec)
        val next = r.months.value.payoffPlan(dec)
        assertEquals(listOf("small"), next.paidOff.map { it.id })
        assertEquals(130_00L, next.debts[0].payment)
        assertTrue(next.changesPlan)
        r.update(dec) { it.withPayoffPlan(next) }
        val m = r.month(dec)
        assertEquals(listOf(100_00L, 0L, 130_00L), listOf("big", "small", "mid").map { m.line(it)!!.planned })
        assertEquals(80_00L, m.line("mid")!!.debtMinimum)
        assertTrue(!r.months.value.payoffPlan(dec).changesPlan)
        assertEquals(230_00L, r.months.value.payoffPlan(dec).monthly)
    }

    @Test fun lastPaymentIsOnlyWhatIsOwed() {
        assertEquals(listOf(20_00L, 90_00L, 40_00L), splitPayments(150_00, listOf(50_00L to 20_00L, 30_00L to 90_00L, 40_00L to 500_00L)))
        assertEquals(listOf(20_00L, 0L), splitPayments(150_00, listOf(50_00L to 20_00L, 0L to 0L)))
        // planning less than the minimums still shows the minimums
        assertEquals(listOf(50_00L, 40_00L), splitPayments(10_00, listOf(50_00L to 200_00L, 40_00L to 300_00L)))
    }

    @Test fun interestDelaysPayoffOrPreventsIt() {
        fun free(rate: Long, planned: Long) = mapOf(dec to Month(dec, listOf(Group("d", "Debt", lines = listOf(
            Line("a", "A", planned = planned, isDebt = true, debtStart = 1000_00, debtRate = rate),
        ))))).payoffPlan(dec).debtFreeBy
        assertEquals(dec.plusMonths(9), free(0, 100_00))
        // 2% a month on what is left, starting after the first payment, leaves 2.12 for a twelfth
        assertEquals(dec.plusMonths(11), free(24_00, 100_00))
        assertNull(free(24_00, 10_00))
        assertNull(free(0, 0))
    }

    @Test fun debtBalanceIsShared() {
        val r = debtRepo(dec)
        r.saveTx(tx("2026-12-05", -20_00, "small"))
        assertTrue("Small $50 (balance remaining $100)" in MonthPlan(r.month(dec), r.months.value).text)
        assertTrue("Debt,Small,50.00,,,100.00" in files.read("exports/" + r.exportPlan(dec))!!)
        assertTrue("New $10\n" in MonthPlan(r.month(dec), r.months.value).text + "\n")
    }

    @Test fun movingItems() {
        val list = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), list.movedUp { it == "b" })
        assertEquals(listOf("a", "c", "b"), list.movedDown { it == "b" })
        assertEquals(list, list.movedUp { it == "a" })
        assertEquals(list, list.movedDown { it == "c" })
        assertEquals(list, list.movedDown { it == "x" })
    }

    @Test fun suggestionsCarryOverToASeparateBudgetByName() {
        val r = repo(nov)
        r.update(dec) { it.copy(groups = listOf(Group(name = "Other", lines = listOf(Line("x", "Rent"), Line("y", "FOOD"))))) }
        r.saveTx(tx("2026-11-02", -20_00, "food", "ALDI"))
        assertEquals("y", r.suggestLine(tx("2026-12-05", -30_00, payee = "ALDI"))?.id)
        assertNull(r.suggestLine(tx("2026-12-05", -30_00, payee = "Someone new")))
    }

    @Test fun undoingAChoiceOrADelete() {
        val r = repo()
        bank("12/03/2026,ALDI,-20.00")
        r.importWaitingFiles()
        val tx = r.month(dec).untracked.single()
        val before = r.month(dec)
        r.saveTx(tx.copy(splits = listOf(Split("food", tx.amount))))
        assertTrue(r.month(dec).untracked.isEmpty())
        r.restoreTx(tx)
        assertEquals(before, r.month(dec))
        r.deleteTx(tx)
        r.restoreTx(tx)
        assertEquals(before, r.month(dec))
        // it's still known, so importing the file again doesn't double it
        bank("12/03/2026,ALDI,-20.00")
        assertEquals(1, r.importWaitingFiles()!!.duplicates)
    }

    @Test fun moneyFormat() {
        assertEquals("-$1,234,567.05", formatMoney(-1234567_05))
        assertEquals("$0.09", formatMoney(9))
    }
}
