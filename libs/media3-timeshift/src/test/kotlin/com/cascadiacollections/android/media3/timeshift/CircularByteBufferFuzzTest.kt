package com.cascadiacollections.android.media3.timeshift

import assertk.assertThat
import assertk.assertions.isEqualTo
import com.code_intelligence.jazzer.api.FuzzedDataProvider
import com.code_intelligence.jazzer.junit.FuzzTest

/**
 * Model-based fuzz test: drives [CircularByteBuffer] and a deliberately naive reference
 * through the same random sequence of operations and compares everything observable after
 * each one. The reference keeps every byte ever written in a growing list, so it has no
 * wrap-around, no lazily allocated storage and no index arithmetic to get wrong.
 *
 * Single-threaded on purpose. The blocking and wake-up behaviour between a producer and a
 * consumer thread is covered by `CircularByteBufferTest`; this is about the cursor
 * arithmetic, which is where a ring buffer hides its bugs.
 */
class CircularByteBufferFuzzTest {

    /** What the buffer promises, written the slow and obvious way. */
    private class Reference(val capacity: Int) {
        val written = ArrayList<Byte>()
        var readCursor = 0
        var ended = false
        var generation = 0L
        var everWritten = false

        val oldest: Int get() = maxOf(0, written.size - capacity)
        val available: Int get() = written.size - readCursor
        val seekBackAvailable: Int get() = readCursor - oldest

        fun write(bytes: List<Byte>, epoch: Long?) {
            if (bytes.isEmpty() || (epoch != null && epoch != generation)) return
            everWritten = true
            written += bytes
            readCursor = maxOf(readCursor, oldest)
        }

        fun read(length: Int): List<Byte> {
            val count = minOf(length, available)
            return written.subList(readCursor, readCursor + count).toList().also { readCursor += count }
        }

        fun retire() {
            ended = false
            generation++
        }
    }

    @FuzzTest
    fun matchesReferenceModel(data: FuzzedDataProvider) {
        val capacity = data.consumeInt(1, MAX_CAPACITY)
        val buffer = CircularByteBuffer(capacity)
        val model = Reference(capacity)

        repeat(data.consumeInt(0, MAX_STEPS)) {
            when (data.consumeInt(0, 7)) {
                0 -> write(buffer, model, data)

                1 -> read(buffer, model, data)

                2 -> {
                    val bytes = data.pickValue(SEEK_DISTANCES).takeIf { it != PICK_IN_RANGE }
                        ?: data.consumeInt(0, 2 * capacity)
                    buffer.seekBack(bytes)
                    model.readCursor -= bytes.coerceIn(0, model.seekBackAvailable)
                }

                3 -> {
                    buffer.goLive()
                    model.readCursor = model.written.size
                }

                4 -> {
                    buffer.clear()
                    model.written.clear()
                    model.readCursor = 0
                    model.retire()
                }

                5 -> {
                    buffer.signalEndOfStream()
                    model.ended = true
                }

                6 -> {
                    // A producer that finishes late reports with the epoch it started in.
                    val epoch = model.generation - data.consumeInt(0, 1)
                    buffer.signalEndOfStream(epoch)
                    if (epoch == model.generation) model.ended = true
                }

                else -> {
                    val epoch = buffer.resumeStream()
                    model.retire()
                    assertThat(epoch, "epoch for the new producer").isEqualTo(model.generation)
                }
            }
            assertSameState(buffer, model)
        }
    }

    private fun write(buffer: CircularByteBuffer, model: Reference, data: FuzzedDataProvider) {
        val padding = data.consumeInt(0, 2)
        val length = data.consumeInt(-1, 3 * model.capacity)
        val epoch = when (data.consumeInt(0, 2)) {
            0 -> null
            1 -> model.generation
            else -> model.generation - 1
        }
        // The bytes sit inside a larger array, as they do in the producer's read buffer.
        val bytes = data.consumeBytes(maxOf(0, length)).copyOf(maxOf(0, length))
        val source = ByteArray(padding) + bytes + ByteArray(padding)
        buffer.write(source, padding, length, epoch)
        model.write(bytes.toList(), epoch)
    }

    private fun read(buffer: CircularByteBuffer, model: Reference, data: FuzzedDataProvider) {
        val padding = data.consumeInt(0, 2)
        val length = data.consumeInt(-1, 2 * model.capacity)
        // An empty buffer whose producer is still running parks the reader, by design.
        if (length > 0 && model.available == 0 && !model.ended) return
        val destination = ByteArray(padding + maxOf(0, length) + padding) { UNTOUCHED }
        val read = buffer.read(destination, padding, length)
        when {
            length <= 0 -> assertThat(read).isEqualTo(0)

            model.available == 0 -> assertThat(read).isEqualTo(CircularByteBuffer.END_OF_STREAM)

            else -> {
                val expected = model.read(length)
                assertThat(read).isEqualTo(expected.size)
                assertThat(destination.toList(), "bytes read, and nothing written outside them").isEqualTo(
                    List(padding) { UNTOUCHED } + expected + List(padding + length - expected.size) { UNTOUCHED }
                )
            }
        }
    }

    private fun assertSameState(buffer: CircularByteBuffer, model: Reference) {
        assertThat(buffer.available(), "available").isEqualTo(model.available)
        assertThat(buffer.isLive(), "isLive").isEqualTo(model.available == 0)
        assertThat(buffer.isEndOfStream(), "isEndOfStream").isEqualTo(model.ended)
        assertThat(buffer.seekBackAvailable(), "seekBackAvailable").isEqualTo(model.seekBackAvailable)
        assertThat(buffer.canSeekBack(model.seekBackAvailable), "canSeekBack at the limit").isEqualTo(true)
        assertThat(buffer.canSeekBack(model.seekBackAvailable + 1), "canSeekBack past the limit").isEqualTo(false)
        assertThat(buffer.isAllocated, "storage is allocated by the first write").isEqualTo(model.everWritten)
    }

    private companion object {
        const val MAX_CAPACITY = 16
        const val MAX_STEPS = 64
        const val UNTOUCHED: Byte = 0x55
        const val PICK_IN_RANGE = 0

        /** Edge distances for `seekBack`, or [PICK_IN_RANGE] to draw one near the capacity. */
        val SEEK_DISTANCES = listOf(PICK_IN_RANGE, PICK_IN_RANGE, PICK_IN_RANGE, -1, Int.MIN_VALUE, Int.MAX_VALUE)
    }
}
