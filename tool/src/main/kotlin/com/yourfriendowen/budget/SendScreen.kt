package com.yourfriendowen.budget

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp

/** Emails [text] through the user's Gmail. After the first time, only SEND is needed. */
class SendScreen(activity: SealedLightActivity, private val subject: String, private val text: String) : BudgetScreen<Unit>(activity) {
    private var settings by mutableStateOf(App.mail.load())

    private fun change(new: MailSettings) {
        settings = new
        App.mail.save(new)
    }

    private fun askAddress(title: String, current: String, onAddress: (String) -> Unit) =
        askText(title, current, capitalize = false) { typed ->
            val address = typed.replace(" ", "")
            if (isEmailAddress(address)) onAddress(address) else App.message.value = "That doesn't look like an email address."
        }

    private fun send() {
        val missing = when {
            settings.to.isEmpty() -> "Add who to send it to."
            settings.from.isEmpty() -> "Add your Gmail address."
            settings.password.isEmpty() -> "Add your app password."
            else -> null
        }
        if (missing != null) App.message.value = missing else App.send(settings, subject, text)
    }

    @Composable
    override fun Content() {
        val sending by App.sending.collectAsState()
        Page("Email", bottom = listOf(LightBarButton.Text(if (sending) "SENDING" else "SEND", enabled = !sending) { send() })) {
            ItemRow("To", settings.to.ifEmpty { "Add" }, onClick = { askAddress("Send to", settings.to) { change(settings.copy(to = it)) } })
            ItemRow("Subject", null, subject)
            Heading("Your Gmail")
            ItemRow("From", settings.from.ifEmpty { "Add" }, onClick = { askAddress("Your Gmail address", settings.from) { change(settings.copy(from = it)) } })
            ItemRow("App password", if (settings.password.isEmpty()) "Add" else "Saved", onClick = {
                askText("App password", capitalize = false, password = true) { typed ->
                    val clean = cleanAppPassword(typed)
                    if (clean != null) change(settings.copy(password = clean))
                    else App.message.value = "An app password is 16 letters. It isn't your usual Google password."
                }
            })
            if (settings.password.isEmpty()) {
                LightText(
                    "Make an app password on a computer at myaccount.google.com/apppasswords. It is kept encrypted on this phone.",
                    LightTextVariant.Detail, Modifier.padding(top = 0.5f.gridUnitsAsDp()), lighten = true,
                )
            } else {
                ItemRow("Remove my Gmail", onClick = {
                    confirm("Remove your Gmail from Budget? To cut it off fully, also delete the app password in your Google account.", "REMOVE") {
                        App.mail.clear()
                        settings = MailSettings()
                    }
                })
            }
        }
    }
}
