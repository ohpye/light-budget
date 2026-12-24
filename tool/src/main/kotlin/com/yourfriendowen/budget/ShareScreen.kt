package com.yourfriendowen.budget

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.common.BitMatrix
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import java.time.LocalDate
import java.time.YearMonth

private const val QR = "qr"
private const val EMAIL = "email"
private val shareChoices = listOf("" to listOf(QR to "QR code", EMAIL to "Email"))

class ShareScreen(activity: SealedLightActivity) : BudgetScreen<Unit>(activity) {
    private var start by mutableStateOf(weekStart(LocalDate.now()))

    private fun choose(summary: WeekSummary) = navigateTo({ PickScreen(it, "Share", shareChoices) }) { choice ->
        if (choice == EMAIL) navigateTo({ SendScreen(it, summary.title(), summary.text()) })
        else navigateTo({ CodeScreen(it, "this week's summary", summary.emailLink()) })
    }

    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val summary = weekSummary(months, start, LocalDate.now())
        Page(
            "${summary.start.label()} to ${summary.end.label()}",
            bottom = listOf(
                LightBarButton.Text("PREV") { start = start.minusWeeks(1) },
                LightBarButton.Text("SHARE") { choose(summary) },
                LightBarButton.Text("NEXT") { start = start.plusWeeks(1) },
            ),
        ) {
            LightText(summary.text(), LightTextVariant.Paragraph)
            Heading("Other ways")
            ItemRow("Save as a file", onClick = {
                val name = repo.exportWeek(summary)
                App.message.value = "Saved $name.\n\nDownload it on your computer: Tool Manager, Budget, Exports."
            })
        }
    }
}

class SharePlanScreen(activity: SealedLightActivity, month: YearMonth) : BudgetScreen<Unit>(activity) {
    private var ym by mutableStateOf(month)

    private fun choose(plan: MonthPlan) = navigateTo({ PickScreen(it, "Share", shareChoices) }) { choice ->
        if (choice == EMAIL) navigateTo({ SendScreen(it, plan.title, plan.text) }) else showCode(plan)
    }

    private fun showCode(plan: MonthPlan) {
        val link = plan.emailLink()
        if (link != null) navigateTo({ CodeScreen(it, "the ${ym.label()} plan", link) })
        else App.message.value = "This plan is too long for one code. Email it instead."
    }

    @Composable
    override fun Content() {
        val months by repo.months.collectAsState()
        val month = months[ym]?.takeIf { it.hasBudget }
        val plan = remember(months, ym) { month?.let { MonthPlan(it, months) } }
        Page(
            ym.label(),
            bottom = listOf(
                LightBarButton.Text("PREV") { ym = ym.minusMonths(1) },
                plan?.let { LightBarButton.Text("SHARE") { choose(plan) } },
                LightBarButton.Text("NEXT") { ym = ym.plusMonths(1) },
            ),
        ) {
            if (plan == null) {
                LightText("No budget for this month yet.", LightTextVariant.Paragraph)
                return@Page
            }
            LightText(plan.text, LightTextVariant.Paragraph)
            Heading("Other ways")
            ItemRow("Save as a spreadsheet", onClick = {
                val name = repo.exportPlan(ym)
                App.message.value = "Saved $name.\n\nDownload it on your computer: Tool Manager, Budget, Exports."
            })
        }
    }
}

/** Shows [link] as a code; [what] names its contents in the instructions. */
class CodeScreen(activity: SealedLightActivity, private val what: String, private val link: String) : BudgetScreen<Unit>(activity) {
    @Composable
    override fun Content() = Page("Share", scroll = false) {
        val code = remember(link) { qrCode(link) }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) { QrCode(code) }
        LightText(
            "Scan with the other phone's camera. It opens an email with $what.",
            LightTextVariant.Detail,
            Modifier.fillMaxWidth().padding(vertical = 0.5f.gridUnitsAsDp()),
            align = TextAlign.Center,
        )
    }
}

private fun qrCode(text: String): BitMatrix = QRCodeWriter().encode(
    text, BarcodeFormat.QR_CODE, 0, 0,
    // Low error correction keeps the squares big; nothing will smudge a screen.
    mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 4),
)

/** Always dark on light with its margin, whatever the theme, because many cameras need that. */
@Composable
private fun QrCode(code: BitMatrix) {
    Canvas(Modifier.fillMaxSize()) {
        // Whole pixels per square, so no hairlines show between them.
        val square = (minOf(size.width, size.height) / code.width).toInt().coerceAtLeast(1).toFloat()
        val side = square * code.width
        val left = ((size.width - side) / 2).toInt().toFloat()
        val top = ((size.height - side) / 2).toInt().toFloat()
        drawRect(Color.White, Offset(left, top), Size(side, side))
        for (y in 0 until code.height) for (x in 0 until code.width) {
            if (code.get(x, y)) drawRect(Color.Black, Offset(left + x * square, top + y * square), Size(square, square))
        }
    }
}
