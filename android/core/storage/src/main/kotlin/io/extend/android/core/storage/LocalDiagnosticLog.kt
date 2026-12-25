package io.extend.android.core.storage

import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Local-only bounded diagnostic log stored exclusively in app-private storage (no network,
 * no cloud backup, no secrets). Automatically redacts pairing codes, hex tokens, URL fragments,
 * and SDP credential fields before writing.
 */
class LocalDiagnosticLog(context: Context) {
    private val logFile = File(File(context.applicationContext.filesDir, DIR_NAME), FILE_NAME)
    private val timeFormat = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val generation = AtomicLong()
    private val writer = ThreadPoolExecutor(
        1, 1, 0, TimeUnit.MILLISECONDS, ArrayBlockingQueue(64),
        { task -> Thread(task, "extend-log").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardPolicy(),
    )
    @Volatile private var recent = emptyList<String>()

    init {
        enqueue { runCatching { logFile.readLines().takeLast(MAX_LINES) }.getOrDefault(emptyList()) }
    }

    private fun enqueue(lines: () -> List<String>) {
        val epoch = generation.get()
        writer.execute {
            if (generation.get() == epoch) {
                val next = lines()
                if (generation.get() == epoch) recent = next
            }
        }
    }

    fun record(tag: String, message: String, error: Throwable? = null) {
        val now = System.currentTimeMillis()
        val type = error?.javaClass?.simpleName
        // Never retain Throwable objects, exception text or raw peer payloads.
        enqueue {
            val line = timeFormat.format(Date(now)) + " [" + DiagnosticRedactor.sanitize(tag).take(24) +
                "] " + DiagnosticRedactor.sanitize(message) + (type?.let { " | $it" } ?: "")
            appendLines(listOf(line))
        }
    }

    fun recordUncaughtException(threadName: String, throwable: Throwable) {
        val flushed = CountDownLatch(1)
        val frames = throwable.stackTrace.take(8).map { "  at ${it.className}.${it.methodName}:${it.lineNumber}" }
        val type = throwable.javaClass.name
        enqueue {
            try {
                appendLines(listOf(timeFormat.format(Date()) + " [CRASH] " +
                    DiagnosticRedactor.sanitize(threadName) + " " + type) + frames)
            } finally { flushed.countDown() }
        }
        flushed.await(150, TimeUnit.MILLISECONDS)
    }

    fun recordStartup(versionName: String) {
        val abis = Build.SUPPORTED_ABIS.joinToString(",")
        record(
            "APP",
            "Start v$versionName api=${Build.VERSION.SDK_INT} abi=$abis model=${Build.MANUFACTURER}/${Build.MODEL}",
        )
    }

    fun readRecentLines(maxLines: Int = MAX_LINES): List<String> = recent.takeLast(maxLines.coerceIn(0, MAX_LINES))

    fun readAsText(): String = readRecentLines().joinToString("\n")

    fun clear() {
        generation.incrementAndGet()
        recent = emptyList()
        writer.queue.clear()
        writer.execute {
            recent = emptyList()
            runCatching { logFile.delete() }
        }
    }

    private fun appendLines(lines: List<String>): List<String> {
        val next = (recent + lines).takeLast(MAX_LINES)
        runCatching {
            logFile.parentFile?.mkdirs()
            logFile.writeText(next.joinToString("\n", postfix = "\n"))
        }
        return next
    }

    companion object {
        private const val DIR_NAME = "diagnostics"
        private const val FILE_NAME = "extend_diag.log"
        private const val MAX_LINES = 160
    }
}

object DiagnosticRedactor {
    private val hexTokenRegex = Regex("[a-fA-F0-9]{32,}")
    private val pairingCodeRegex = Regex("(?:[A-HJ-NP-Z2-9]{4}[\\s-]*){4}[A-HJ-NP-Z2-9]{4}", RegexOption.IGNORE_CASE)
    private val credential = Regex("""(?i)["']?(?:proof|signature|resumeKey|pairingCode|token|password)["']?\s*[:=].*""")
    private val urlFragmentRegex = Regex("#[^\\s\"'&]+")
    private val sdpSecretRegex = Regex("(a=(?:ice-pwd|ice-ufrag|fingerprint):)[^\\r\\n]+", RegexOption.IGNORE_CASE)

    fun sanitize(raw: String): String {
        if (raw.isEmpty()) return ""
        var out = raw.replace('\r', ' ').replace('\n', ' ')
        out = credential.replace(out, "[redacted]")
        out = urlFragmentRegex.replace(out, "#[redacted]")
        out = sdpSecretRegex.replace(out, "$1[redacted]")
        out = hexTokenRegex.replace(out, "[redacted-hex]")
        out = pairingCodeRegex.replace(out, "[redacted-code]")
        return out.take(400)
    }
}
