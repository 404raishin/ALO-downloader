package com.alo.downloader.host.browser

import com.sun.jna.platform.win32.Kernel32
import com.sun.jna.platform.win32.Win32Exception
import com.sun.jna.platform.win32.WinBase
import com.sun.jna.platform.win32.WinNT.HANDLE
import com.sun.jna.platform.win32.WinNT.HANDLEByReference
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.io.InputStream
import java.io.OutputStream

/**
 * A browser process and the two pipes its DevTools talk through. Nobody else can reach them, which
 * a DevTools port does not offer: that one lets in every program and user of the computer. The
 * browser also ends by itself when ALO is gone, because its pipe ends then.
 */
internal class BrowserPipes(val process: Process, val fromBrowser: InputStream, val toBrowser: OutputStream) {
    companion object {
        fun start(command: List<String>): BrowserPipes = if (Platform.isWindows()) startOnWindows(command) else {
            // Chromium wants them as files 3 and 4, and Java only hands over 0 to 2.
            val shell = listOf("sh", "-c", "exec \"$0\" \"$@\" 3<&0 4>&1 </dev/null >/dev/null 2>&1", command.first(), PIPE)
            val process = ProcessBuilder(shell + command.drop(1)).start()
            BrowserPipes(process, process.inputStream, process.outputStream)
        }

        private fun startOnWindows(command: List<String>): BrowserPipes {
            val commands = Pipe()
            val answers = try { Pipe() } catch (e: Win32Exception) { commands.close(); throw e }
            try {
                val process = synchronized(this) {
                    // Java lets a new process inherit every handle marked so, here just long enough for this one.
                    commands.read.inherit(true)
                    answers.write.inherit(true)
                    try {
                        ProcessBuilder(command.take(1) + PIPE + "$PIPE_HANDLES${commands.read.number},${answers.write.number}" + command.drop(1))
                            .redirectErrorStream(true)
                            .redirectOutput(ProcessBuilder.Redirect.DISCARD)
                            .start()
                    } finally {
                        commands.read.inherit(false)
                        answers.write.inherit(false)
                    }
                }
                // While ALO holds them too, neither side would notice that the other ended.
                Kernel32.INSTANCE.CloseHandle(commands.read)
                Kernel32.INSTANCE.CloseHandle(answers.write)
                return BrowserPipes(process, Reader(answers.read), Writer(commands.write))
            } catch (e: Exception) {
                commands.close()
                answers.close()
                throw e
            }
        }

        private const val PIPE = "--remote-debugging-pipe"
        private const val PIPE_HANDLES = "--remote-debugging-io-pipes="

        private val HANDLE.number get() = Pointer.nativeValue(pointer)

        private fun HANDLE.inherit(on: Boolean) {
            check(Kernel32.INSTANCE.SetHandleInformation(this, WinBase.HANDLE_FLAG_INHERIT, if (on) WinBase.HANDLE_FLAG_INHERIT else 0))
        }

        private fun check(done: Boolean) {
            if (!done) throw Win32Exception(Kernel32.INSTANCE.GetLastError())
        }
    }

    private class Pipe {
        val read: HANDLE
        val write: HANDLE

        init {
            val ends = List(2) { HANDLEByReference() }
            check(Kernel32.INSTANCE.CreatePipe(ends[0], ends[1], null, 0))
            read = ends[0].value
            write = ends[1].value
        }

        fun close() {
            Kernel32.INSTANCE.CloseHandle(read)
            Kernel32.INSTANCE.CloseHandle(write)
        }
    }

    /** Closed by its reader at the end: Windows would hang on closing it under a waiting read. */
    private class Reader(private val handle: HANDLE) : InputStream() {
        private val count = IntByReference()

        override fun read(): Int = ByteArray(1).let { if (read(it, 0, 1) < 1) -1 else it[0].toInt() and 0xff }

        override fun read(target: ByteArray, offset: Int, length: Int): Int {
            val part = ByteArray(length)
            if (!Kernel32.INSTANCE.ReadFile(handle, part, length, count, null)) return -1
            part.copyInto(target, offset, 0, count.value)
            return count.value
        }

        override fun close() {
            Kernel32.INSTANCE.CloseHandle(handle)
        }
    }

    private class Writer(private val handle: HANDLE) : OutputStream() {
        private val count = IntByReference()

        override fun write(byte: Int) = write(byteArrayOf(byte.toByte()))

        override fun write(source: ByteArray, offset: Int, length: Int) {
            var at = offset
            while (at < offset + length) {
                val part = source.copyOfRange(at, offset + length)
                if (!Kernel32.INSTANCE.WriteFile(handle, part, part.size, count, null)) throw java.io.IOException("the browser's pipe is closed")
                at += count.value
            }
        }

        override fun close() {
            Kernel32.INSTANCE.CloseHandle(handle)
        }
    }
}
