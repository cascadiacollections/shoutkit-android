package com.cascadiacollections.sir.ui.theme

import android.graphics.Bitmap
import assertk.assertThat
import assertk.assertions.isEmpty
import assertk.assertions.isEqualTo
import assertk.assertions.isGreaterThan
import assertk.assertions.isNotNull
import assertk.assertions.isNull
import coil3.ImageLoader
import coil3.asImage
import coil3.memory.MemoryCache
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppImageLoaderTest {

    private val loader: ImageLoader = AppImageLoader.create(RuntimeEnvironment.getApplication())
    private val cache: MemoryCache = checkNotNull(loader.memoryCache)

    private fun cacheArtwork(name: String): MemoryCache.Key {
        val key = MemoryCache.Key(name)
        cache[key] = MemoryCache.Value(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).asImage())
        return key
    }

    @Test
    fun `releasing drops everything the cache was keeping`() {
        val keys = (1..40).map { cacheArtwork("station-$it") }
        assertThat(cache.size).isGreaterThan(0L)

        AppImageLoader.releaseMemoryCache()

        assertThat(cache.size).isEqualTo(0L)
        assertThat(cache.keys).isEmpty()
        keys.forEach { assertThat(cache[it]).isNull() }
    }

    @Test
    fun `the cache keeps its limit and caches again after a release`() {
        val limit = cache.maxSize
        assertThat(limit).isGreaterThan(0L)

        repeat(10) { round ->
            cacheArtwork("before-$round")
            AppImageLoader.releaseMemoryCache()
            assertThat(cache.keys).isEmpty()

            val key = cacheArtwork("after-$round")
            assertThat(cache[key]).isNotNull()
        }

        assertThat(cache.maxSize).isEqualTo(limit)
    }

    @Test
    fun `releasing twice in a row is harmless`() {
        cacheArtwork("station")

        AppImageLoader.releaseMemoryCache()
        AppImageLoader.releaseMemoryCache()

        assertThat(cache.keys).isEmpty()
    }
}
