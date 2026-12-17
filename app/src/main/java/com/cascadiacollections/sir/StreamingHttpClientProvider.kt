package com.cascadiacollections.sir

import android.util.Log
import com.cascadiacollections.sir.core.playback.IcyMetaInt
import com.cascadiacollections.sir.core.playback.LogRedaction
import com.cascadiacollections.sir.okhttp.streaming.ConnectionReuseRecorder
import com.cascadiacollections.sir.okhttp.streaming.StationConnectionPrewarmer
import com.cascadiacollections.sir.okhttp.streaming.StreamingHttpClientFactory
import java.util.concurrent.TimeUnit
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient

/**
 * Process-wide OkHttp client provider for media streaming, extending [StreamingHttpClientFactory]
 * with cleartext support for legacy Icecast/Shoutcast HTTP streams and debug header logging.
 */
object StreamingHttpClientProvider {
    /**
     * Whether each stream request reused a warm connection, for time-to-first-audio. Its clock is
     * `SystemClock.elapsedRealtime`, the one [RadioPlaybackService] measures with.
     */
    val connectionReuse = ConnectionReuseRecorder(nowMs = android.os.SystemClock::elapsedRealtime)

    /** Lazily initialized shared [OkHttpClient] instance reused across playback components. */
    val client: OkHttpClient by lazy {
        StreamingHttpClientFactory.newBuilder()
            .writeTimeout(10, TimeUnit.SECONDS)
            .eventListenerFactory(connectionReuse)
            // The factory only allows modern TLS, which makes OkHttp itself refuse any
            // http:// URL before the network security config is even consulted. Station
            // streams are arbitrary third-party hosts and many are HTTP-only Icecast /
            // Shoutcast servers, so cleartext has to be allowed alongside TLS here.
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.CLEARTEXT))
            // Media3 reads icy-metaint leniently; drop a header the other clients would refuse.
            .addInterceptor(IcyMetaInt.HeaderFilter)
            .apply {
                if (BuildConfig.DEBUG) {
                    // Station URLs can carry tokens: log their host and port only.
                    val logger = okhttp3.logging.HttpLoggingInterceptor.Logger { message ->
                        Log.d(HTTP_LOG_TAG, LogRedaction.urlsIn(message))
                    }
                    addInterceptor(LogRedaction.DropFragment)
                    addInterceptor(
                        okhttp3.logging.HttpLoggingInterceptor(logger).setLevel(
                            okhttp3.logging.HttpLoggingInterceptor.Level.HEADERS
                        )
                    )
                }
            }
            .build()
    }

    /**
     * The process's one warm-up of [client]'s pool. One instance, so its cooldown covers every
     * caller in the process.
     */
    fun prewarmer(context: android.content.Context): StationConnectionPrewarmer = prewarmer
        ?: synchronized(this) {
            prewarmer ?: StationConnectionPrewarmer(
                client = client,
                conditions = { DeviceConditions.prewarmConditions(context.applicationContext) }
            ).also { prewarmer = it }
        }

    @Volatile
    private var prewarmer: StationConnectionPrewarmer? = null

    private const val HTTP_LOG_TAG = "OkHttp"
}
