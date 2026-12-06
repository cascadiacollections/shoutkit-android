package com.cascadiacollections.sir.ui.theme

import android.content.Context
import coil3.ImageLoader
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.cascadiacollections.sir.core.artwork.WebPageArtworkGuard
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit
import okhttp3.OkHttpClient

/**
 * Builds the app's shared Coil [ImageLoader] with a short, bounded call timeout.
 *
 * Coil's own default network engine builds a plain `OkHttpClient()` with no call
 * timeout at all, which would let a dead station artwork URL hang indefinitely rather
 * than failing fast into [com.cascadiacollections.sir.ui.StationRow]'s icon fallback.
 *
 * [WebPageArtworkGuard] fails a 200 response that is really a web page (a broadcaster's
 * maintenance page on the old icon path) before Coil caches it or tries to decode it.
 */
object AppImageLoader {

    private const val TIMEOUT_SECONDS = 10L

    // Built once and reused: the callFactory lambda below can be invoked more than
    // once, and a fresh OkHttpClient per call would defeat connection pooling.
    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .addInterceptor(WebPageArtworkGuard)
            .build()
    }

    // The loader handed to Coil as its singleton, so [releaseMemoryCache] can reach its cache
    // without asking Coil for the singleton (which would build one in a UI-less process).
    @Volatile
    private var current: WeakReference<ImageLoader>? = null

    /** Creates a Coil [ImageLoader] backed by the shared timeout-bounded [OkHttpClient]. */
    fun create(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components {
            add(OkHttpNetworkFetcherFactory(callFactory = { client }))
        }
        .build()
        .also { current = WeakReference(it) }

    /**
     * Drops the decoded artwork the loader is keeping for reuse. Called when the app's UI goes
     * away (see `UiPresence`).
     *
     * Coil sizes this cache at a fraction of the app's heap limit and gives it back only on
     * `onTrimMemory`, which the system does not send while playback keeps the process in the
     * foreground. Without this, the artwork from a browsing session stays resident for as long
     * as the radio plays with the screen off.
     *
     * Only the reuse cache goes: images a screen is still showing are held by that screen, the
     * disk cache is untouched, and the cache's size limit is unchanged, so it simply refills
     * when the UI is used again. Notification and lock-screen artwork is loaded by the media
     * session, not by this loader. Safe from any thread, and a no-op before the first [create].
     */
    fun releaseMemoryCache() {
        current?.get()?.memoryCache?.clear()
    }
}
