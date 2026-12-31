package com.alo.downloader.host.windows

import com.alo.downloader.host.AppLog
import com.sun.jna.Native
import com.sun.jna.win32.StdCallLibrary
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArraySet
import kotlin.concurrent.thread

/** Only one ALO runs per data folder. A second start hands its arguments to the first and ends. */
class SingleInstance private constructor(private val lock: RandomAccessFile, private val server: ServerSocket) : AutoCloseable {
    /** For an ALO that is ending: later starts wait until it is gone and then run themselves. */
    fun stopAnswering() = server.close()

    override fun close() {
        server.close()
        lock.close()
        running -= this
    }

    companion object {
        private val FORMAT = ListSerializer(String.serializer())

        /** Or the garbage collector would close the lock and a second ALO could start. */
        private val running = CopyOnWriteArraySet<SingleInstance>()
        private const val MAX_MESSAGE = 1 shl 20
        private const val DONE = "ok"

        /**
         * Null when another ALO runs and got [arguments]. [onStart] is called for every later start,
         * with its arguments, on a thread of its own: bring the window to the front there.
         */
        fun claim(folder: File, arguments: List<String>, onStart: (List<String>) -> Unit): SingleInstance? {
            folder.mkdirs()
            val address = File(folder, "running.txt")
            // The first ALO may still be starting or just ending, so one try is not enough.
            repeat(TRIES) {
                val lock = RandomAccessFile(File(folder, "running.lock"), "rw")
                // Windows gives the lock up by itself when ALO crashes.
                if (runCatching { lock.channel.tryLock() }.getOrNull() != null) return serve(lock, address, onStart)
                lock.close()
                if (handOver(address, arguments)) return null
                Thread.sleep(PAUSE_MS)
            }
            throw IOException("Another ALO is running but does not answer")
        }

        private fun serve(lock: RandomAccessFile, address: File, onStart: (List<String>) -> Unit): SingleInstance {
            val server = ServerSocket(0, 10, InetAddress.getLoopbackAddress())
            // Other users of this computer can reach the port, but not read the file with the secret.
            val secret = ByteArray(16).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }
            address.writeText("${server.localPort}\n$secret\n${ProcessHandle.current().pid()}")
            thread(name = "single-instance", isDaemon = true) {
                while (!server.isClosed) {
                    try {
                        server.accept().use { answer(it, secret, onStart) }
                    } catch (e: Exception) {
                        if (!server.isClosed) AppLog.write('W', "SingleInstance", "A second start failed: $e")
                    }
                }
            }
            return SingleInstance(lock, server).also { running += it }
        }

        private fun answer(client: Socket, secret: String, onStart: (List<String>) -> Unit) {
            client.soTimeout = 2000
            val message = String(client.getInputStream().readNBytes(MAX_MESSAGE))
            if (message.substringBefore('\n') != secret) return
            val arguments = Json.decodeFromString(FORMAT, message.substringAfter('\n'))
            client.getOutputStream().write(DONE.toByteArray())
            thread(name = "second-start") { onStart(arguments) }
        }

        private fun handOver(address: File, arguments: List<String>): Boolean = try {
            val (port, secret, pid) = address.readLines()
            // Windows lets only the program the user just started bring a window to the front.
            windows("AllowSetForegroundWindow", false) { Foreground.INSTANCE.AllowSetForegroundWindow(pid.toInt()) }
            Socket().use { socket ->
                socket.connect(InetSocketAddress(InetAddress.getLoopbackAddress(), port.toInt()), 2000)
                socket.soTimeout = 5000
                socket.getOutputStream().write((secret + "\n" + Json.encodeToString(FORMAT, arguments)).toByteArray())
                socket.shutdownOutput()
                String(socket.getInputStream().readBytes()) == DONE
            }
        } catch (e: Exception) {
            AppLog.write('I', "SingleInstance", "The running ALO does not answer yet: $e")
            false
        }

        private const val TRIES = 40
        private const val PAUSE_MS = 250L
    }

    @Suppress("FunctionName")
    private interface Foreground : StdCallLibrary {
        fun AllowSetForegroundWindow(process: Int): Boolean

        companion object {
            val INSTANCE: Foreground by lazy { Native.load("user32", Foreground::class.java) }
        }
    }
}
