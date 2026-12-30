package com.alo.downloader.host.python

import com.alo.downloader.host.AppLog
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.win32.WinNT.HANDLE
import com.sun.jna.win32.W32APIOptions

/** A process and everything it starts, ended together. */
internal interface ProcessTree {
    fun kill()

    companion object {
        /** Call before the process may start others: only later ones belong to it. */
        fun of(process: Process): ProcessTree =
            if (Platform.isWindows()) runCatching { JobObject(process) }.getOrElse {
                AppLog.write('W', "ProcessTree", "No job object, falling back to the process list", it)
                Descendants(process)
            } else {
                Descendants(process)
            }
    }
}

private class Descendants(private val process: Process) : ProcessTree {
    override fun kill() {
        val children = process.descendants().toList()
        process.destroyForcibly()
        children.forEach { it.destroyForcibly() }
    }
}

/** Windows ends the job's processes when its last handle closes, so none outlives ALO, even after a crash. */
private class JobObject(process: Process) : ProcessTree {
    private var handle: HANDLE? = null

    init {
        val job = Kernel.CreateJobObjectW(null, null) ?: error("CreateJobObject: ${Native.getLastError()}")
        try {
            val limits = ExtendedLimits().apply { limitFlags = KILL_ON_JOB_CLOSE }
            check(Kernel.SetInformationJobObject(job, EXTENDED_LIMIT_INFORMATION, limits, limits.size())) {
                "SetInformationJobObject: ${Native.getLastError()}"
            }
            val target = Kernel.OpenProcess(PROCESS_TERMINATE or PROCESS_SET_QUOTA, false, process.pid().toInt())
                ?: error("OpenProcess: ${Native.getLastError()}")
            try {
                check(Kernel.AssignProcessToJobObject(job, target)) { "AssignProcessToJobObject: ${Native.getLastError()}" }
            } finally {
                Kernel.CloseHandle(target)
            }
        } catch (e: Throwable) {
            Kernel.CloseHandle(job)
            throw e
        }
        handle = job
    }

    @Synchronized
    override fun kill() {
        val job = handle ?: return
        handle = null
        Kernel.TerminateJobObject(job, 1)
        Kernel.CloseHandle(job)
    }

    /** JOBOBJECT_EXTENDED_LIMIT_INFORMATION. */
    @Structure.FieldOrder(
        "perProcessUserTime", "perJobUserTime", "limitFlags", "minWorkingSet", "maxWorkingSet", "activeProcesses",
        "affinity", "priority", "scheduling", "ioCounters", "processMemory", "jobMemory", "peakProcess", "peakJob",
    )
    class ExtendedLimits : Structure() {
        @JvmField var perProcessUserTime = 0L
        @JvmField var perJobUserTime = 0L
        @JvmField var limitFlags = 0
        @JvmField var minWorkingSet: Pointer? = null
        @JvmField var maxWorkingSet: Pointer? = null
        @JvmField var activeProcesses = 0
        @JvmField var affinity: Pointer? = null
        @JvmField var priority = 0
        @JvmField var scheduling = 0
        @JvmField var ioCounters = LongArray(6)
        @JvmField var processMemory: Pointer? = null
        @JvmField var jobMemory: Pointer? = null
        @JvmField var peakProcess: Pointer? = null
        @JvmField var peakJob: Pointer? = null
    }

    @Suppress("FunctionName")
    private interface Kernel32 : Library {
        fun CreateJobObjectW(security: Pointer?, name: String?): HANDLE?
        fun SetInformationJobObject(job: HANDLE, kind: Int, info: Structure, size: Int): Boolean
        fun AssignProcessToJobObject(job: HANDLE, process: HANDLE): Boolean
        fun TerminateJobObject(job: HANDLE, exitCode: Int): Boolean
        fun OpenProcess(access: Int, inherit: Boolean, pid: Int): HANDLE?
        fun CloseHandle(handle: HANDLE): Boolean
    }

    private companion object {
        val Kernel: Kernel32 = Native.load("kernel32", Kernel32::class.java, W32APIOptions.DEFAULT_OPTIONS)
        const val EXTENDED_LIMIT_INFORMATION = 9
        const val KILL_ON_JOB_CLOSE = 0x2000
        const val PROCESS_TERMINATE = 0x0001
        const val PROCESS_SET_QUOTA = 0x0100
    }
}
