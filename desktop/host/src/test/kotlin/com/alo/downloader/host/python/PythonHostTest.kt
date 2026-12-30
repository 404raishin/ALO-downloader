package com.alo.downloader.host.python

import com.alo.downloader.host.python.PythonWorker.Companion.args
import com.alo.downloader.host.python.PythonWorker.Companion.text
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** [PythonHost] against a stand-in for alo_host.py that misbehaves. */
class PythonHostTest {
    @get:Rule val folder = TemporaryFolder()

    private fun withHost(work: (PythonHost) -> Unit) {
        val found = PythonTools.find()
        assumeNotNull(found)
        File(folder.root, PythonTools.HOST).writeText(HOST)
        PythonHost(PythonTools(found!!.python, listOf(folder.root), null, null, null), File(folder.root, "cache")).use(work)
    }

    private fun PythonHost.ask(op: String, events: PythonEvents? = null) = callBlocking(op, args(), events).text

    @Test
    fun `a listener that fails does not leave its answers to the next call`() = withHost { host ->
        assertThrows(IllegalStateException::class.java) {
            host.ask("lines", object : PythonEvents { override fun onLine(stream: String, line: String) = error("listener") })
        }
        assertEquals("hello", host.ask("hello"))
    }

    @Test
    fun `a flood of odd errors, a huge line and a death are survived`() = withHost { host ->
        assertEquals("flooded", host.ask("flood"))
        assertEquals(30_000_000, host.ask("huge")!!.length)
        val error = assertThrows(PythonException::class.java) { host.ask("die") }
        assertTrue(error.message, "code 7" in error.message!! && "last words" in error.message!!)
        assertEquals("hello", host.ask("hello"))
    }

    private companion object {
        val HOST = """
            import json, os, sys
            def say(**message):
                sys.stdout.write(json.dumps(message) + "\n"); sys.stdout.flush()
            for line in sys.stdin:
                op = json.loads(line)["op"]
                if op == "lines":
                    for n in range(3): say(line=["out", str(n)])
                    say(result="of lines")
                elif op == "flood":
                    for n in range(50_000): sys.stderr.buffer.write(b"[#1 \xff\xfe 100%]\n")
                    say(result="flooded")
                elif op == "huge":
                    say(result="x" * 30_000_000)
                elif op == "die":
                    say(line=["out", "still fine"])
                    sys.stderr.write("last words\n"); sys.stderr.flush(); os._exit(7)
                else:
                    say(result=op)
        """.trimIndent()
    }
}
