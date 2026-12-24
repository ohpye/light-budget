package com.yourfriendowen.budget

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.EOFException
import java.io.File
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/** Who mail is sent from and to. [password] is a Google app password, never the account's own. */
data class MailSettings(val from: String = "", val password: String = "", val to: String = "")

/** A problem worth showing to the user as it is. */
class MailException(message: String) : Exception(message)

private const val GMAIL_HOST = "smtp.gmail.com"
private const val GMAIL_PORT = 465
private const val TIMEOUT_MS = 20_000

private val ADDRESS = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(\\.[A-Za-z0-9-]+)+")
fun isEmailAddress(text: String) = text.length <= 254 && ADDRESS.matches(text)

/** Google shows app passwords as four groups of four, but the spaces aren't part of them. */
fun cleanAppPassword(text: String): String? = text.filterNot { it.isWhitespace() }.lowercase()
    .takeIf { p -> p.length == 16 && p.all { it in 'a'..'z' || it in '0'..'9' } }

/** Encrypted from the first byte, and only to a server that proves it is [host]. */
fun tlsSocket(host: String, port: Int): Socket {
    val socket = SSLSocketFactory.getDefault().createSocket() as SSLSocket
    try {
        socket.soTimeout = TIMEOUT_MS
        // Java checks that a certificate is genuine by default, but not that it is for this host.
        socket.sslParameters = socket.sslParameters.apply { endpointIdentificationAlgorithm = "HTTPS" }
        socket.connect(java.net.InetSocketAddress(host, port), TIMEOUT_MS)
        socket.startHandshake()
        return socket
    } catch (e: Exception) {
        socket.close()
        throw e
    }
}

/** Sends one plain text message through the user's own Gmail. Blocks, so call it off the main thread. */
fun sendMail(settings: MailSettings, subject: String, text: String, connect: () -> Socket = { tlsSocket(GMAIL_HOST, GMAIL_PORT) }) {
    // These go into the conversation with the server as they are, so nothing else may be in them.
    require(isEmailAddress(settings.from) && isEmailAddress(settings.to)) { "bad address" }
    var handedOver = false
    try {
        connect().use { socket ->
            socket.soTimeout = TIMEOUT_MS
            val input = socket.getInputStream().bufferedReader(Charsets.UTF_8)
            val output = socket.getOutputStream()

            /** Reads one reply, which can take several lines, and returns its code. */
            fun reply(): Int {
                while (true) {
                    val line = input.readLine() ?: throw EOFException()
                    if (line.length < 4 || line[3] != '-') return line.take(3).toIntOrNull() ?: throw MailException("Gmail gave an answer Budget didn't understand.")
                }
            }

            fun say(line: String, expect: Int, problem: String) {
                output.write((line + "\r\n").toByteArray()); output.flush()
                if (reply() != expect) throw MailException(problem)
            }

            val general = "Gmail wouldn't take the message. Try again later."
            if (reply() != 220) throw MailException(general)
            say("EHLO budget.local", 250, general)
            val login = Base64.getEncoder().encodeToString("\u0000${settings.from}\u0000${settings.password}".toByteArray())
            say("AUTH PLAIN $login", 235, "Gmail didn't accept that address and app password. Check both, or make a new app password.")
            say("MAIL FROM:<${settings.from}>", 250, general)
            say("RCPT TO:<${settings.to}>", 250, "Gmail didn't accept the address ${settings.to}.")
            say("DATA", 354, general)
            val encode = Base64.getEncoder()
            val message = listOf(
                "From: <${settings.from}>",
                "To: <${settings.to}>",
                "Subject: =?UTF-8?B?${encode.encodeToString(subject.take(40).toByteArray())}?=",
                "MIME-Version: 1.0",
                "Content-Type: text/plain; charset=UTF-8",
                "Content-Transfer-Encoding: base64",
                "",
                Base64.getMimeEncoder().encodeToString(text.replace("\n", "\r\n").toByteArray()),
                ".",
            ).joinToString("\r\n")
            handedOver = true
            say(message, 250, general)
            // it is sent by now, so a problem saying goodbye doesn't matter
            runCatching { say("QUIT", 221, "") }
        }
    } catch (e: MailException) {
        throw e
    } catch (e: Exception) {
        throw MailException(
            when {
                handedOver -> "The connection dropped at the end, so it may or may not have sent. Check your Sent folder."
                e is UnknownHostException || e is ConnectException || e is NoRouteToHostException -> "No connection. Check that the phone is online."
                e is SocketTimeoutException -> "Gmail took too long to answer. Try again."
                e is SSLException -> "Couldn't make a secure connection to Gmail, so nothing was sent."
                else -> "Couldn't send. Try again."
            },
        )
    }
}

/** Scrambles text with a key that never leaves the phone's secure storage. */
class KeystoreBox(private val alias: String) {
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getEntry(alias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
        }.generateKey()
    }

    fun seal(text: String): ByteArray {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        return cipher.iv + cipher.doFinal(text.toByteArray())
    }

    fun open(sealed: ByteArray): String {
        val cipher = Cipher.getInstance(MODE)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, IV_BYTES))
        return String(cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES))
    }

    private companion object {
        const val MODE = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

/** Keeps the mail settings, encrypted, in [file], which must be outside the shared folder. */
class MailStore(private val file: File, private val box: KeystoreBox = KeystoreBox("mail")) {
    /** Anything that can't be read, such as after a restore to a new phone, is entered again. */
    fun load(): MailSettings = runCatching {
        val (from, password, to) = box.open(file.readBytes()).split("\n")
        MailSettings(from, password, to)
    }.getOrDefault(MailSettings())

    fun save(settings: MailSettings) = file.writeBytes(box.seal(listOf(settings.from, settings.password, settings.to).joinToString("\n")))

    fun clear() { file.delete() }
}
