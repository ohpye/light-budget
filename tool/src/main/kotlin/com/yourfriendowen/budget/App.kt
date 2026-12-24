package com.yourfriendowen.budget

import android.os.SystemClock
import com.thelightphone.sdk.EntryPoint
import com.thelightphone.sdk.LightAlert
import com.thelightphone.sdk.LightEntryPoint
import com.thelightphone.sdk.LightFileShare
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.toolmanager.ClientLeafNode
import com.thelightphone.toolmanager.ClientToolManifest
import com.thelightphone.toolmanager.FileBrowserSpec
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Keeps the budget in the tool's shared folder, which LightOS can back up. */
private class SharedFiles(private val share: LightFileShare) : FileStore {
    override fun list(dir: String): List<String> {
        val now = Clock.System.now()
        return share.list(dir)
            // leave a bank file alone while it may still be uploading
            .filter { it.isFile && (dir != BudgetRepo.IMPORT_DIR || now - it.lastModified > 2.seconds) }
            .map { it.name }
    }

    override fun read(path: String): String? = share.read(path) { it.readText() }
    override fun write(path: String, text: String) = share.writeStream(path) { it.write(text.toByteArray()) }
    override fun delete(path: String) { share.delete(path) }
}

object App {
    private var existing: BudgetRepo? = null

    val message = MutableStateFlow<String?>(null)
    val alert = MutableStateFlow<LightAlert?>(null)

    lateinit var pin: PinLock
        private set
    lateinit var mail: MailStore
        private set
    val locked = MutableStateFlow(false)
    val sending = MutableStateFlow(false)
    private val background = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var leftAt: Long? = null
    private var leftToType = false

    /** True while LightOS's keyboard, which is a separate app, is open for a screen here. */
    var typing = false

    /** The first screen calls this before showing anything, so a new process always starts locked. */
    @Synchronized
    fun repo(context: SealedLightContext): BudgetRepo = existing ?: run {
        pin = PinLock(File(context.filesDir, "pin"))
        mail = MailStore(File(context.filesDir, "mail"))
        locked.value = pin.isSet
        BudgetRepo(SharedFiles(context.fileShare)).also { existing = it }
    }

    /** Keeps going if the user leaves the screen, and says how it went. */
    fun send(settings: MailSettings, subject: String, text: String) {
        if (!sending.compareAndSet(expect = false, update = true)) return
        background.launch {
            message.value = try {
                sendMail(settings, subject, text)
                "Sent to ${settings.to}."
            } catch (e: Exception) {
                e.message ?: "Couldn't send. Try again."
            } finally {
                sending.value = false
            }
        }
    }

    fun onLeft() {
        leftAt = SystemClock.elapsedRealtime()
        // noted now, because typing may be over by the time onReturned is called
        leftToType = typing
    }

    /** Locks each time the tool is opened again, but not on the way back from the keyboard. */
    fun onReturned() {
        val away = SystemClock.elapsedRealtime() - (leftAt ?: return)
        leftAt = null
        if (pin.isSet && !(leftToType && away < TYPING_MS)) locked.value = true
    }

    private const val TYPING_MS = 3 * 60_000L

    /** Files were changed from a computer. If the tool isn't open yet, it reads them when it opens. */
    suspend fun onFilesChanged() = withContext(Dispatchers.IO) {
        val repo = synchronized(this@App) { existing } ?: return@withContext
        repo.reload()
        importFiles(repo)
    }

    suspend fun importFiles(repo: BudgetRepo, sayIfNone: Boolean = false) = withContext(Dispatchers.IO) {
        val result = repo.importWaitingFiles()
        if (result != null) message.value = result.message()
        else if (sayIfNone) message.value = "No bank file is waiting.\n\nOpen Tool Manager on your computer, choose Budget, then Bank files, and upload a CSV."
    }

    /** Makes the phone's scheduled reminders match the budget. */
    suspend fun syncReminders(context: SealedLightContext, repo: BudgetRepo) = withContext(Dispatchers.IO) {
        val notifications = context.notifications
        val wanted = upcomingReminders(repo.months.value, LocalDateTime.now())
        notifications.scheduledAlertIds.value
            .filter { id -> id.startsWith(REMINDER_PREFIX) && wanted.none { it.id == id } }
            // one that is on screen now ends when the user closes it
            .filter { it != alert.value?.id }
            .forEach(notifications::cancel)
        if (!notifications.canScheduleExactAlerts()) return@withContext
        wanted.forEach {
            val at = it.at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            notifications.schedule(it.id, at, it.title, it.text)
        }
    }
}

@EntryPoint
object ToolEntryPoint : LightEntryPoint {
    override suspend fun onAlert(alert: LightAlert): Boolean {
        App.alert.value = alert
        return true
    }

    override fun getToolManagerManifest() = ClientToolManifest(
        title = "Budget",
        roots = listOf(
            ClientLeafNode(
                FileBrowserSpec(
                    label = "Bank files",
                    path = BudgetRepo.IMPORT_DIR,
                    headerText = "Upload a CSV from your bank. Budget reads it the next time it is open, then deletes it from the phone.",
                ),
            ),
            ClientLeafNode(
                FileBrowserSpec(
                    label = "Exports",
                    path = BudgetRepo.EXPORT_DIR,
                    headerText = "Transactions, budget plans and weekly summaries you saved on the phone.",
                ),
            ),
            ClientLeafNode(
                FileBrowserSpec(
                    label = "Budget data",
                    path = BudgetRepo.DATA_DIR,
                    headerText = "One file per month. Copy these to keep a backup, or put them back to restore one.",
                ),
                canBeBackedUp = true,
            ),
        ),
    )

    override suspend fun onToolManagerDataUpdate() {
        delay(3.seconds)
        App.onFilesChanged()
    }
}
