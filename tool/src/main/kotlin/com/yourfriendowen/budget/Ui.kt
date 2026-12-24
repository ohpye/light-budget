package com.yourfriendowen.budget

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightFullscreenModal
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import java.time.LocalDate
import java.time.YearMonth


/**
 * Base for every screen. A screen's Content leaves composition while another is on top, so
 * anything a screen must remember is a property of its class, not a `remember` in Content.
 */
abstract class BudgetScreen<T>(activity: SealedLightActivity) : SimpleLightScreen<T>(activity) {
    protected val repo: BudgetRepo = App.repo(lightContext)

    override fun willShow() = App.onReturned()
    override fun onAppPause() = App.onLeft()

    protected fun askText(title: String, current: String = "", capitalize: Boolean = true, password: Boolean = false, onText: (String) -> Unit) {
        App.typing = true
        editText(title, current, singleLine = true, autoCapitalize = capitalize, password = password, submitLabel = "SAVE") { result ->
            App.typing = false
            if (result is LightTextEditResult.Submitted) onText(result.text.trim())
        }
    }

    protected fun askAmount(title: String, current: Long, percent: Boolean = false, onAmount: (Long) -> Unit) {
        navigateTo({ AmountScreen(it, title, current, percent) }) { onAmount(it) }
    }

    protected fun confirm(question: String, action: String, onConfirm: () -> Unit) {
        navigateTo({ ConfirmScreen(it, question, action) }) { if (it) onConfirm() }
    }

    @Composable
    protected fun Page(
        title: String,
        showBack: Boolean = true,
        right: LightBarButton? = null,
        bottom: List<LightBarButton?> = emptyList(),
        scroll: Boolean = true,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        val colors by LightThemeController.colors.collectAsState()
        val message by App.message.collectAsState()
        val alert by App.alert.collectAsState()
        val locked by App.locked.collectAsState()
        LightTheme(colors = colors) {
            Box(Modifier.fillMaxSize().background(LightThemeTokens.colors.background)) {
                if (locked) Column(Modifier.fillMaxSize().padding(horizontal = 1.5f.gridUnitsAsDp())) {
                    LightTopBar(center = LightTopBarCenter.Text("Budget"))
                    LockedContent()
                } else Column(Modifier.fillMaxSize()) {
                    LightTopBar(
                        leftButton = if (showBack) LightBarButton.LightIcon(LightIcons.BACK, onClick = { goBack() }) else null,
                        center = LightTopBarCenter.Text(title),
                        rightButton = right,
                    )
                    val body = Modifier.weight(1f).fillMaxWidth().padding(start = 1.5f.gridUnitsAsDp())
                    if (scroll) LightScrollView(body, content = content)
                    else Column(body.padding(end = 1.5f.gridUnitsAsDp()), content = content)
                    if (bottom.isNotEmpty()) LightBottomBar(bottom)
                }
                val shownAlert = alert
                val shownMessage = message
                if (shownAlert != null) {
                    LightFullscreenModal("${shownAlert.title}\n${shownAlert.text}", onClose = {
                        shownAlert.dismiss()
                        App.alert.value = null
                    })
                } else if (shownMessage != null && !locked) {
                    LightFullscreenModal(shownMessage, onClose = { App.message.value = null })
                }
            }
        }
    }
}

@Composable
fun Heading(text: String, right: String? = null, onClick: (() -> Unit)? = null) {
    val base = Modifier.fillMaxWidth()
    Row(
        (if (onClick != null) base.lightClickable(onClick = onClick) else base)
            .padding(top = 1.25f.gridUnitsAsDp(), bottom = 0.25f.gridUnitsAsDp()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightText(text, LightTextVariant.Detail, Modifier.weight(1f), lighten = true, maxLines = 1, overflow = TextOverflow.Ellipsis)
        if (right != null) LightText(right, LightTextVariant.Detail, lighten = true)
    }
}

/** A name on the left and a value on the right, with optional small print under it. */
@Composable
fun ItemRow(name: String, value: String? = null, detail: String? = null, onClick: (() -> Unit)? = null) {
    val base = Modifier.fillMaxWidth()
    Column((if (onClick != null) base.lightClickable(onClick = onClick) else base).padding(vertical = 0.4f.gridUnitsAsDp())) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LightText(name, LightTextVariant.Paragraph, Modifier.weight(1f).padding(end = 0.5f.gridUnitsAsDp()), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (value != null) LightText(value, LightTextVariant.Paragraph, monospace = true, maxLines = 1)
        }
        if (detail != null) LightText(detail, LightTextVariant.Superfine, lighten = true, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun SwitchRow(name: String, on: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().lightClickable { onChange(!on) }.padding(vertical = 0.4f.gridUnitsAsDp()),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LightText(name, LightTextVariant.Paragraph, Modifier.weight(1f))
        LightIcon(if (on) LightIcons.TOGGLE_STATE_ON else LightIcons.TOGGLE_STATE_OFF)
    }
}

/** Digits 1 to 9, then a row with [left], 0 and [right]. Fills the space that is left. */
@Composable
fun ColumnScope.Keypad(left: String, right: String, onPress: (String) -> Unit) {
    listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf(left, "0", right)).forEach { keys ->
        Row(Modifier.fillMaxWidth().weight(1f)) {
            keys.forEach { key ->
                Box(Modifier.weight(1f).fillMaxSize().lightClickable { onPress(key) }, contentAlignment = Alignment.Center) {
                    LightText(key, LightTextVariant.Heading)
                }
            }
        }
    }
}

/** Number pad that fills in cents from the right, like a card reader: 1 2 5 0 is $12.50. */
class AmountScreen(activity: SealedLightActivity, private val title: String, current: Long, private val percent: Boolean = false) : BudgetScreen<Long>(activity) {
    private val cents = androidx.compose.runtime.mutableLongStateOf(kotlin.math.abs(current))
    private var untouched = true

    private fun press(key: String) {
        // The first digit replaces the old amount; delete edits it.
        val now = if (untouched && key != "DEL") 0L else cents.longValue
        untouched = false
        val next = when (key) {
            "DEL" -> now / 10
            "00" -> now * 100
            else -> now * 10 + key.toLong()
        }
        if (next <= if (percent) 100_00L else MAX_CENTS) cents.longValue = next
    }

    @Composable
    override fun Content() = Page(title, scroll = false, bottom = listOf(LightBarButton.Text("SAVE") { goBack(cents.longValue) })) {
        LightText(if (percent) formatPercent(cents.longValue) else formatMoney(cents.longValue), LightTextVariant.Subtitle, Modifier.fillMaxWidth(), align = TextAlign.Center, maxLines = 1)
        Keypad("00", "DEL") { press(it) }
    }

    private companion object { const val MAX_CENTS = 99_999_999_99L }
}

class ConfirmScreen(activity: SealedLightActivity, private val question: String, private val action: String) : BudgetScreen<Boolean>(activity) {
    @Composable
    override fun Content() = Page("", scroll = false, bottom = listOf(LightBarButton.Text(action) { goBack(true) })) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            LightText(question, LightTextVariant.Copy, align = TextAlign.Center)
        }
    }
}

/** Picks one item from a list. */
class PickScreen(
    activity: SealedLightActivity,
    private val title: String,
    private val sections: List<Pair<String, List<Pair<String, String>>>>,
) : BudgetScreen<String>(activity) {
    @Composable
    override fun Content() = Page(title) {
        sections.forEach { (heading, items) ->
            if (heading.isNotEmpty()) Heading(heading)
            items.forEach { (id, name) -> ItemRow(name, onClick = { goBack(id) }) }
        }
    }
}

class DateScreen(activity: SealedLightActivity, private val current: LocalDate) : BudgetScreen<LocalDate>(activity) {
    private val shown = androidx.compose.runtime.mutableStateOf(YearMonth.from(current))

    @Composable
    override fun Content() = Page(
        shown.value.label(),
        scroll = false,
        bottom = listOf(
            LightBarButton.Text("PREV") { shown.value = shown.value.minusMonths(1) },
            LightBarButton.Text("TODAY") { goBack(LocalDate.now()) },
            LightBarButton.Text("NEXT") { shown.value = shown.value.plusMonths(1) },
        ),
    ) {
        val ym = shown.value
        val blanks = ym.atDay(1).dayOfWeek.value % 7 // weeks start on Sunday
        val cells = List(blanks) { 0 } + (1..ym.lengthOfMonth())
        Row(Modifier.fillMaxWidth()) {
            "SMTWTFS".forEach { LightText(it.toString(), LightTextVariant.Superfine, Modifier.weight(1f), align = TextAlign.Center, lighten = true) }
        }
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth().weight(1f)) {
                (week + List(7 - week.size) { 0 }).forEach { day ->
                    val cell = Modifier.weight(1f).fillMaxSize()
                    Box(if (day > 0) cell.lightClickable { goBack(ym.atDay(day)) } else cell, contentAlignment = Alignment.Center) {
                        if (day > 0) LightText(day.toString(), LightTextVariant.Paragraph, underline = ym.atDay(day) == current)
                    }
                }
            }
        }
    }
}
