package io.extend.android.core.storage

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Local-only bounded diagnostic log stored exclusively in app-private storage (no network,
 * no cloud backup, no secrets). Automatically redacts pairing codes, hex tokens, URL fragments,
 * and SDP credential fields before writing.
 */
class LocalDiagnosticLog(context: Context) {
    private val logFile = File(File(context.applicationContext.filesDir, DIR_NAME), FILE_NAME)
    private val lock = Any()
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)

    fun record(tag: String, message: String, error: Throwable? = null) {
        val line = buildString {
            append(formatTimestamp(System.currentTimeMillis()))
            append(' ')
            append('[')
            append(tag.take(24))
            append("] ")
            append(DiagnosticRedactor.sanitize(message))
            if (error != null) {
                append(" | ")
                append(error::class.java.simpleName)
                val errMsg = error.message?.takeIf { it.isNotBlank() }
                if (errMsg != null) {
                    append(": ")
                    append(DiagnosticRedactor.sanitize(errMsg))
                }
            }
        }
        appendLines(listOf(line))
    }

    fun recordUncaughtException(threadName: String, throwable: Throwable) {
        val lines = ArrayList<String>(12)
        val ts = formatTimestamp(System.currentTimeMillis())
        lines.add(
            "$ts [CRASH] Uncaught in thread=${DiagnosticRedactor.sanitize(threadName)}: " +
                "${throwable::class.java.name}: ${DiagnosticRedactor.sanitize(throwable.message.orEmpty())}",
        )
        throwable.stackTrace.take(8).forEach { frame ->
            lines.add("  at ${frame.className}.${frame.methodName}(${frame.fileName}:${frame.lineNumber})")
        }
        appendLines(lines)
    }

    fun recordStartup(versionName: String) {
        val abis = Build.SUPPORTED_ABIS.joinToString(",")
        record(
            "APP",
            "Start v$versionName api=${Build.VERSION.SDK_INT} abi=$abis model=${Build.MANUFACTURER}/${Build.MODEL}",
        )
    }

    fun readRecentLines(maxLines: Int = MAX_LINES): List<String> = synchronized(lock) {
        if (!logFile.isFile) return emptyList()
        runCatching {
            val all = logFile.readLines(Charsets.UTF_8)
            if (all.size <= maxLines) all else all.takeLast(maxLines)
        }.getOrElse { emptyList() }
    }

    fun readAsText(): String = readRecentLines().joinToString("\n")

    fun clear() {
        synchronized(lock) {
            runCatching { if (logFile.exists()) logFile.delete() }
        }
    }

    private fun appendLines(newLines: List<String>) {
        synchronized(lock) {
            runCatching {
                logFile.parentFile?.mkdirs()
                val existing = if (logFile.isFile) {
                    logFile.readLines(Charsets.UTF_8)
                } else {
                    emptyList()
                }
                val combined = (existing + newLines).takeLast(MAX_LINES)
                logFile.writeText(combined.joinToString("\n") + "\n", Charsets.UTF_8)
            }
        }
    }

    private fun formatTimestamp(nowMs: Long): String = synchronized(timeFormat) {
        timeFormat.format(Date(nowMs))
    }

    companion object {
        private const val DIR_NAME = "diagnostics"
        private const val FILE_NAME = "extend_diag.log"
        private const val MAX_LINES = 160
    }
}

object DiagnosticRedactor {
    private val hexTokenRegex = Regex("\\b[a-fA-F0-9]{32,128}\\b")
    private val pairingCodeRegex = Regex("\\b[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{20}\\b")
    private val groupedPairingRegex = Regex("\\b(?:[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{4}[\\s-]){4}[ABCDEFGHJKLMNPQRSTUVWXYZ23456789]{4}\\b")
    private val urlFragmentRegex = Regex("#[^\\s\"'&]+")
    private val sdpSecretRegex = Regex("(a=(?:ice-pwd|ice-ufrag|fingerprint):)[^\\r\\n]+", RegexOption.IGNORE_CASE)

    fun sanitize(raw: String): String {
        if (raw.isEmpty()) return ""
        var out = raw.replace('\r', ' ').replace('\n', ' ')
        out = urlFragmentRegex.replace(out, "#[redacted]")
        out = sdpSecretRegex.replace(out, "$1[redacted]")
        out = hexTokenRegex.replace(out, "[redacted-hex]")
        out = groupedPairingRegex.replace(out, "[redacted-code]")
        out = pairingCodeRegex.replace(out, "[redacted-code]")
        return out.take(400)
    }
}
