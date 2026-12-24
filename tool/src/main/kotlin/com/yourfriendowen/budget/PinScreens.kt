package com.yourfriendowen.budget

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp

private fun PinLock.Result.message(): String = when (this) {
    PinLock.Result.Correct -> ""
    PinLock.Result.Wrong -> "Wrong PIN"
    is PinLock.Result.Wait -> if (seconds > 90) "Too many tries. Wait ${(seconds + 59) / 60} minutes." else "Too many tries. Wait $seconds seconds."
}

/** Shows dots for the digits typed, and calls [onDone] when OK is tapped. */
@Composable
private fun ColumnScope.PinPad(hint: String, onDone: (String) -> Unit) {
    var typed by remember { mutableStateOf("") }
    LightText("•".repeat(typed.length).ifEmpty { " " }, LightTextVariant.Subtitle, Modifier.fillMaxWidth(), align = TextAlign.Center, maxLines = 1)
    LightText(hint, LightTextVariant.Detail, Modifier.fillMaxWidth(), align = TextAlign.Center, lighten = true)
    Keypad("DEL", "OK") { key ->
        when (key) {
            "DEL" -> typed = typed.dropLast(1)
            "OK" -> { val pin = typed; typed = ""; onDone(pin) }
            else -> if (typed.length < 8) typed += key
        }
    }
}

/** Takes the place of whatever screen was open until the PIN is entered. */
@Composable
fun ColumnScope.LockedContent() {
    var hint by remember { mutableStateOf("Enter your PIN") }
    PinPad(hint) { pin ->
        val result = App.pin.check(pin)
        if (result == PinLock.Result.Correct) App.locked.value = false else hint = result.message()
    }
}

class PinEntryScreen(activity: SealedLightActivity, private val title: String, private val isNew: Boolean) : BudgetScreen<String>(activity) {
    private var hint by mutableStateOf(if (isNew) "4 to 8 digits" else "")

    @Composable
    override fun Content() = Page(title, scroll = false) {
        PinPad(hint) { pin ->
            if (isNew && !PinLock.isValid(pin)) hint = "Use 4 to 8 digits" else goBack(pin)
        }
    }
}

class PinSettingsScreen(activity: SealedLightActivity) : BudgetScreen<Unit>(activity) {
    private var isSet by mutableStateOf(App.pin.isSet)

    private fun choosePin() = navigateTo({ PinEntryScreen(it, "New PIN", isNew = true) }) { first ->
        navigateTo({ PinEntryScreen(it, "Enter it again", isNew = true) }) { second ->
            if (first == second) {
                App.pin.set(first)
                isSet = true
                App.message.value = "PIN saved.\n\nIf you forget it, there is no way to reset it."
            } else {
                App.message.value = "Those didn't match, so nothing was changed."
            }
        }
    }

    private fun withCurrentPin(action: () -> Unit) = navigateTo({ PinEntryScreen(it, "Current PIN", isNew = false) }) { pin ->
        val result = App.pin.check(pin)
        if (result == PinLock.Result.Correct) action() else App.message.value = result.message()
    }

    @Composable
    override fun Content() = Page("PIN lock") {
        if (isSet) {
            ItemRow("Change PIN", onClick = { withCurrentPin { choosePin() } })
            ItemRow("Turn off", onClick = { withCurrentPin { App.pin.clear(); isSet = false } })
        } else {
            ItemRow("Set a PIN", onClick = { choosePin() })
        }
        LightText(
            "Budget asks for the PIN each time you open it. Bill reminders still show without it.\n\n" +
                "Someone who can unlock this phone and open Tool Manager could still copy the budget files to a computer.",
            LightTextVariant.Detail,
            Modifier.padding(top = 1f.gridUnitsAsDp()),
            lighten = true,
        )
    }
}
