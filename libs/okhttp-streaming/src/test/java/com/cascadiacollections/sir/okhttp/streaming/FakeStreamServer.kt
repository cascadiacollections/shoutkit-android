package com.cascadiacollections.sir.okhttp.streaming

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLServerSocketFactory

/**
 * A raw-socket stream server on 127.0.0.1 that answers like the servers stations run on, counting
 * the audio bytes it manages to write before the client goes away. Raw sockets rather than
 * MockWebServer because the misbehaving servers are the point: `ICY 200 OK` status lines, audio in
 * answer to HEAD, and endless bodies.
 *
 * Audio is paced like a 160 kbit/s stream: [burstBytes] at once (Icecast's burst-on-connect),
 * then 1 KiB every 50 ms.
 */
class FakeStreamServer(
    private val behavior: Behavior,
    private val burstBytes: Int = 0,
    tls: SSLServerSocketFactory? = null
) : Closeable {

    enum class Behavior(val label: String) {
        /** HTTP/1.1 with keep-alive: HEAD gets headers only, GET gets a short body. */
        CORRECT_HEAD("HTTP/1.1, HEAD answered correctly"),

        /** SHOUTcast v1: `ICY 200 OK` and audio for any method, until the client closes. */
        SHOUTCAST_V1("SHOUTcast v1, ICY 200 OK, HEAD streams"),

        /** Icecast answering HEAD like GET: `HTTP/1.0 200 OK` and audio until the client closes. */
        ICECAST_STREAMS_HEAD("Icecast-like, HTTP/1.0, HEAD streams"),

        /** Icecast answering HEAD with headers only, then closing (HTTP/1.0, no keep-alive). */
        ICECAST_HEAD_THEN_CLOSE("Icecast-like, HTTP/1.0, HEAD headers then close"),

        /** HTTP/1.1 server that ignores HEAD and streams chunked audio until the client closes. */
        HTTP11_STREAMS_HEAD("HTTP/1.1 chunked, HEAD streams")
    }

    private val server: ServerSocket =
        (tls?.createServerSocket(0, BACKLOG, LOOPBACK) ?: ServerSocket(0, BACKLOG, LOOPBACK))
    private val sockets = CopyOnWriteArrayList<Socket>()

    /** Audio (body) bytes written successfully, across every connection. */
    val bodyBytes = AtomicLong()

    /** TCP connections accepted. */
    val connections = AtomicInteger()

    /** Requests received, as "METHOD n" where n is the connection's 1-based number. */
    val requests = CopyOnWriteArrayList<String>()

    /** Responses written in full (body included and counted), as "METHOD n", in the order they finished. */
    private val responded = LinkedBlockingQueue<String>()

    val port: Int get() = server.localPort

    fun url(path: String = "/stream"): String =
        "${if (server is javax.net.ssl.SSLServerSocket) "https" else "http"}://localhost:$port$path"

    init {
        Thread({ acceptLoop() }, "fake-stream-accept").apply { isDaemon = true }.start()
    }

    private fun acceptLoop() {
        while (!server.isClosed) {
            val socket = try {
                server.accept()
            } catch (_: IOException) {
                return
            }
            sockets += socket
            val number = connections.incrementAndGet()
            Thread({ serve(socket, number) }, "fake-stream-$number").apply { isDaemon = true }.start()
        }
    }

    private fun serve(socket: Socket, number: Int) {
        socket.use {
            try {
                val input = socket.getInputStream()
                val output = socket.getOutputStream()
                while (true) {
                    val method = readRequest(input) ?: return
                    requests += "$method $number"
                    val keepAlive = respond(method, output)
                    responded += "$method $number"
                    if (!keepAlive) return
                }
            } catch (_: IOException) {
                // The client went away.
            }
        }
    }

    /** Answers one request; returns whether the connection may carry another. */
    private fun respond(method: String, output: OutputStream): Boolean = when (behavior) {
        Behavior.CORRECT_HEAD -> {
            if (method == "HEAD") {
                output.writeAscii("HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\nicy-name:Fake\r\n\r\n")
            } else {
                output.writeAscii(
                    "HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\nContent-Length: $SHORT_BODY\r\n\r\n"
                )
                writeBody(output, SHORT_BODY)
            }
            true
        }

        Behavior.SHOUTCAST_V1 -> {
            output.writeAscii("ICY 200 OK\r\nicy-name:Fake\r\ncontent-type:audio/mpeg\r\nicy-br:160\r\n\r\n")
            streamForever(output, chunked = false)
        }

        Behavior.ICECAST_STREAMS_HEAD -> {
            output.writeAscii(
                "HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nicy-name:Fake\r\n" +
                    "Cache-Control: no-cache\r\n\r\n"
            )
            streamForever(output, chunked = false)
        }

        Behavior.ICECAST_HEAD_THEN_CLOSE -> {
            output.writeAscii("HTTP/1.0 200 OK\r\nContent-Type: audio/mpeg\r\nicy-name:Fake\r\n\r\n")
            if (method != "HEAD") streamForever(output, chunked = false)
            false
        }

        Behavior.HTTP11_STREAMS_HEAD -> {
            output.writeAscii("HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\nTransfer-Encoding: chunked\r\n\r\n")
            streamForever(output, chunked = true)
        }
    }

    /** Streams until the client goes away, when a write throws. */
    private fun streamForever(output: OutputStream, chunked: Boolean): Nothing {
        if (burstBytes > 0) writeBody(output, burstBytes, chunked)
        while (true) {
            writeBody(output, CHUNK, chunked)
            Thread.sleep(PACE_MS)
        }
    }

    private fun writeBody(output: OutputStream, size: Int, chunked: Boolean = false) {
        val audio = ByteArray(size) { i -> if (i % 2 == 0) 0xFF.toByte() else 0xFB.toByte() }
        if (chunked) output.writeAscii("${size.toString(HEX)}\r\n")
        output.write(audio)
        if (chunked) output.writeAscii("\r\n")
        output.flush()
        bodyBytes.addAndGet(size.toLong())
    }

    /**
     * Waits for the server to finish writing its next response to [method] and returns it as
     * "METHOD n". The client can read the last body byte before the server thread has counted it
     * in [bodyBytes]; once this returns, the count includes that response.
     */
    fun awaitResponse(method: String): String {
        while (true) {
            val next = responded.poll(AWAIT_RESPONSE_SECONDS, TimeUnit.SECONDS)
                ?: error("No $method response finished within $AWAIT_RESPONSE_SECONDS s; requests: $requests")
            if (next.substringBefore(' ') == method) return next
        }
    }

    private fun readRequest(input: InputStream): String? {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            val b = input.read()
            if (b < 0) return null
            head.append(b.toChar())
        }
        return head.toString().substringBefore(' ')
    }

    private fun OutputStream.writeAscii(text: String) = write(text.toByteArray(Charsets.US_ASCII))

    override fun close() {
        server.close()
        sockets.forEach { socket -> val _ = runCatching { socket.close() } }
    }

    companion object {
        const val CHUNK = 1024
        const val PACE_MS = 50L
        const val SHORT_BODY = 4096
        private const val HEX = 16
        private const val BACKLOG = 16
        private const val AWAIT_RESPONSE_SECONDS = 10L
        private val LOOPBACK: InetAddress = InetAddress.getLoopbackAddress()
    }
}
