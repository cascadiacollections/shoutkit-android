package com.cascadiacollections.sir.okhttp.streaming

import android.os.Process
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * Opens short-lived requests to likely stream hosts so their DNS and connection-pool entries
 * are ready for playback. Callers opt in explicitly; this class never prewarms by default.
 *
 * @param client HTTP client whose connection pool and DNS cache are warmed.
 * @param isPowerSaveMode Returns `true` when device battery saver should suppress prewarming.
 * @param execute Background dispatcher used to perform the HEAD requests asynchronously.
 */
class StationConnectionPrewarmer(
    private val client: OkHttpClient,
    private val isPowerSaveMode: () -> Boolean,
    private val execute: ((() -> Unit) -> Unit) = ::runInBackground
) {

    /**
     * Asynchronously issues HEAD requests to up to two distinct hosts extracted from [streamUrls],
     * unless power-save mode is active.
     */
    fun prewarm(streamUrls: Iterable<String>) {
        if (isPowerSaveMode()) return

        val urls = streamUrls.asSequence()
            .mapNotNull { it.toHttpUrlOrNull() }
            .distinctBy { "${it.scheme}://${it.host}:${it.port}" }
            .take(MAX_HOSTS)
            .toList()
        if (urls.isEmpty()) return

        execute {
            urls.forEach { url ->
                // Best-effort: a failed HEAD must not surface. The Result is discarded on purpose.
                val _ = runCatching {
                    client.newCall(Request.Builder().url(url).head().build()).execute().use { }
                }
            }
        }
    }

    private companion object {
        const val MAX_HOSTS = 2

        fun runInBackground(task: () -> Unit) {
            Thread {
                Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                task()
            }.start()
        }
    }
}
