package com.cascadiacollections.android.audiolevels

import java.nio.ByteBuffer
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Something a playback engine hands rendered PCM to: a level meter, a loudness or silence
 * detector, a recorder. The engine owns the tap; plug-ins only see buffers.
 *
 * [process] runs on the engine's audio thread (Media3's playback thread for a
 * `TeeAudioProcessor`), never the main thread, and must not block. Read what you need from
 * [pcm] between its position and limit without moving them; it is not yours after the call.
 */
fun interface AudioTapPlugin {
    /** Processes rendered [pcm] audio between its current position and limit on the audio thread. */
    fun process(pcm: ByteBuffer, encoding: PcmEncoding, channelCount: Int, sampleRate: Int)
}

/**
 * The engine side of [AudioTapPlugin]: a thread-safe set plug-ins are added to and removed from
 * on any thread, and that the engine dispatches to from its audio thread. One engine tap, any
 * number of plug-ins. Dispatching to an empty set costs one read of an empty array.
 */
class AudioTapPluginSet {
    private val plugins = CopyOnWriteArrayList<AudioTapPlugin>()

    /** Adds [plugin]. Adding one already present (by identity) does nothing. */
    fun add(plugin: AudioTapPlugin) {
        plugins.addIfAbsent(plugin)
    }

    /** Removes [plugin] from the set if present. */
    fun remove(plugin: AudioTapPlugin) {
        plugins.remove(plugin)
    }

    /** Whether no plug-ins are currently registered. */
    val isEmpty: Boolean get() = plugins.isEmpty()

    /** Number of currently registered plug-ins. */
    val size: Int get() = plugins.size

    /**
     * Hands [pcm] to every plug-in, in the order they were added. Iterates a snapshot, so a
     * plug-in that adds or removes taps from inside [AudioTapPlugin.process] can't deadlock.
     */
    fun dispatch(pcm: ByteBuffer, encoding: PcmEncoding, channelCount: Int, sampleRate: Int) {
        for (plugin in plugins) {
            plugin.process(pcm, encoding, channelCount, sampleRate)
        }
    }
}
