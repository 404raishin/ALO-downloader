package com.alo.downloader.engine.ytdlp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeToolsTest {
    @Test
    fun `takes top-level shared libraries except the interpreter`() {
        assertTrue(NativeTools.isSharedLib("usr/lib/libcrypto.so.3"))
        assertTrue(NativeTools.isSharedLib("usr/lib/libc++_shared.so"))
        assertTrue(NativeTools.isSharedLib("usr/lib/libz.so.1"))
        assertFalse(NativeTools.isSharedLib("usr/lib/libpython3.12.so.1.0"))
        assertFalse(NativeTools.isSharedLib("usr/lib/python3.12/lib-dynload/_ssl.cpython-312.so"))
        assertFalse(NativeTools.isSharedLib("usr/lib/engines-3/capi.so"))
        assertFalse(NativeTools.isSharedLib("usr/lib/pkgconfig/zlib.pc"))
        assertFalse(NativeTools.isSharedLib("usr/bin/python3"))
    }

    @Test
    fun `recognises symlink entries`() {
        assertEquals("libz.so.1.3.1", NativeTools.symlinkTarget("libz.so.1.3.1".toByteArray()))
        assertEquals("libc++_shared.so", NativeTools.symlinkTarget("libc++_shared.so".toByteArray()))
        val elf = byteArrayOf(0x7f, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0)
        assertNull(NativeTools.symlinkTarget(elf))
        assertNull(NativeTools.symlinkTarget(ByteArray(0)))
        assertNull(NativeTools.symlinkTarget("../../etc/passwd".toByteArray()))
        assertNull(NativeTools.symlinkTarget(ByteArray(300) { 'a'.code.toByte() }))
    }
}
