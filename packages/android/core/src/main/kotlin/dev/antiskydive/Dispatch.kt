package dev.antiskydive

import java.net.HttpURLConnection
import java.net.URI
import java.util.concurrent.ExecutorService
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Sends a report payload in [SkydiveMode.REPORT] mode when `reportUrl` is set. */
public fun interface ReportSender {
    /** Sends [json] to [url]. Must not block the caller and must never throw. */
    public fun send(url: String, json: String)

    public companion object {
        /** POSTs `application/json` with `HttpURLConnection` on a single background daemon thread. */
        @JvmField
        public val HTTP: ReportSender = HttpReportSender
    }
}

/**
 * Routes a detection through global handlers and the configured mode (Web: `dispatchSkydive`).
 *
 * Order: [AntiSkydive.onSkydive] handlers, then [onDetect], then
 * - [SkydiveMode.EVENT]: emitted on [AntiSkydive.events];
 * - [SkydiveMode.THROW]: [error] is thrown;
 * - [SkydiveMode.REPORT]: [report] is called and, if [reportUrl] is set, the JSON is POSTed.
 *
 * @throws SkydiveDetectedException in [SkydiveMode.THROW] mode.
 */
@JvmOverloads
public fun dispatchSkydive(
    error: SkydiveDetectedException,
    mode: SkydiveMode = SkydiveMode.EVENT,
    onDetect: ((SkydiveDetectedException) -> Unit)? = null,
    report: ((SkydiveDetectedException) -> Unit)? = null,
    reportUrl: String? = null,
    reportSender: ReportSender = ReportSender.HTTP,
) {
    AntiSkydive.emitSkydive(error)
    onDetect?.invoke(error)
    when (mode) {
        SkydiveMode.THROW -> throw error
        SkydiveMode.EVENT -> AntiSkydive.emitEvent(error)
        SkydiveMode.REPORT -> {
            report?.invoke(error)
            if (reportUrl != null) {
                try {
                    reportSender.send(reportUrl, error.toJson())
                } catch (t: Throwable) {
                    AntiSkydive.logger.log("report failed", t)
                }
            }
        }
    }
}

private object HttpReportSender : ReportSender {
    private val executor: ExecutorService by lazy {
        ThreadPoolExecutor(0, 1, 30, TimeUnit.SECONDS, LinkedBlockingQueue(32)) { r ->
            Thread(r, "anti-skydive-report").apply { isDaemon = true }
        }.apply { rejectedExecutionHandler = ThreadPoolExecutor.DiscardOldestPolicy() }
    }

    override fun send(url: String, json: String) {
        executor.execute {
            var conn: HttpURLConnection? = null
            try {
                conn = (URI(url).toURL().openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    doOutput = true
                    connectTimeout = 5_000
                    readTimeout = 5_000
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write(json.toByteArray(Charsets.UTF_8)) }
                conn.responseCode
            } catch (t: Throwable) {
                AntiSkydive.logger.log("report to $url failed", t)
            } finally {
                conn?.disconnect()
            }
        }
    }
}
