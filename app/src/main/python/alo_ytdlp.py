"""Bridge between ALO (Kotlin, via Chaquopy) and yt-dlp, run inside the app's own Python.

Each ``run`` call is yt-dlp's command line (``yt_dlp.main(argv)``) executed in-process on the
calling thread. Several calls may run at once on different threads, so nothing here swaps
global state per call:

* output: sys.stdout / sys.stderr are routed per thread (alo_streams), and every YoutubeDL
  object created during a call gets that call's writers, so lines printed from yt-dlp's
  worker threads (concurrent fragments) stay with their call;
* progress: a progress hook reports percent / ETA / speed to the Java callback;
* cancellation: ``cancel(call_id)`` sets a flag checked by the progress hooks, kills the child
  processes the call started (ffmpeg, aria2c, QuickJS) and raises KeyboardInterrupt in the
  calling thread for the extraction phase, where no hook runs.

The Java callback has two methods: ``onLine(str stream, str line)`` with stream "out" or
"err", and ``onProgress(float percent, int eta_seconds, float speed_bytes_per_second)``
where -1 means unknown.

yt-dlp updated in-app is the official zipapp (``yt-dlp-<version>.zip`` files in the update
directory). The newest file is put first on sys.path; the pip copy bundled with the APK is
the fallback, and wins once an app update made it as new as the file.
"""

import ctypes
import os
import sys
import tempfile
import threading

import alo_streams
import alo_versions

_lock = threading.RLock()
_local = threading.local()
_calls = {}
_cancelled_early = set()
_active = 0
_loaded_path = None  # zipapp in use, None for the bundled copy
_bundled_version = None
_ERR_LIMIT = 512 * 1024


def configure(keys, values):
    """Sets environment variables for the processes yt-dlp starts (ffmpeg, aria2c, QuickJS)."""
    for key, value in zip(keys, values):
        key, value = str(key), str(value)
        if key == "PATH":
            current = os.environ.get("PATH", "")
            if value not in current.split(":"):
                os.environ["PATH"] = (current + ":" + value) if current else value
        else:
            os.environ[key] = value
    # QuickJS gets the challenge script through a temporary file.
    tmp = os.environ.get("TMPDIR")
    if tmp:
        os.makedirs(tmp, exist_ok=True)
        tempfile.tempdir = tmp


# --- choosing the yt-dlp copy ---------------------------------------------------------------

def _zipapps(update_dir):
    if not update_dir or not os.path.isdir(update_dir):
        return []
    files = [os.path.join(update_dir, f) for f in os.listdir(update_dir) if f.endswith(".zip")]
    return sorted(files, key=lambda f: (os.path.getmtime(f), f), reverse=True)


def _is_outdated(zipapp, update_dir):
    global _bundled_version
    if _bundled_version is None:
        _bundled_version = alo_versions.bundled("yt_dlp", update_dir)
    return alo_versions.is_outdated(os.path.basename(zipapp)[:-len(".zip")], _bundled_version)


def _purge_modules():
    for name in list(sys.modules):
        if name in ("yt_dlp", "yt_dlp_ejs") or name.startswith(("yt_dlp.", "yt_dlp_ejs.")):
            del sys.modules[name]


def _set_path(path):
    global _loaded_path
    if _loaded_path:
        while _loaded_path in sys.path:
            sys.path.remove(_loaded_path)
        sys.path_importer_cache.pop(_loaded_path, None)
    if path:
        sys.path.insert(0, path)
    _loaded_path = path
    _purge_modules()


def _import():
    import yt_dlp
    from yt_dlp import version as v
    _patch(yt_dlp)
    return yt_dlp, v.__version__


def _load(update_dir):
    """Returns the yt_dlp module, switching to the newest zipapp when no call is running."""
    with _lock:
        if _active == 0:
            candidates = [z for z in _zipapps(update_dir) if not _is_outdated(z, update_dir)]
            for wanted in candidates + [None]:
                if wanted == _loaded_path:
                    break
                _set_path(wanted)
                if wanted is None or _imports_from(wanted):
                    break
                # Broken download: drop it and try the next copy (finally the bundled one).
                _log("cannot load %s" % wanted)
                _set_path(None)
                _remove(wanted)
            # Older and outdated zipapps are no longer imported from; remove them.
            for stale in _zipapps(update_dir):
                if stale != _loaded_path:
                    _remove(stale)
        return _import()[0]


def _imports_from(path):
    try:
        yt_dlp = _import()[0]
        return os.path.abspath(yt_dlp.__file__).startswith(os.path.abspath(path) + os.sep)
    except Exception as exc:
        _log("import from %s failed: %r" % (path, exc))
        return False


def _log(message):
    """Writes to the process log (logcat under Chaquopy), never into a call's output."""
    stream = getattr(sys.stderr, "fallback", None) or sys.__stderr__ or sys.stderr
    try:
        stream.write("alo_ytdlp: %s\n" % message)
        stream.flush()
    except Exception:
        pass


def _remove(path):
    try:
        os.remove(path)
    except OSError:
        pass


def version(update_dir=None):
    _load(update_dir)
    from yt_dlp import version as v
    return v.__version__


def curl_cffi_version():
    """curl_cffi's version when it imports (yt-dlp's browser impersonation), else "".

    ALO's arm64 builds bundle it; other builds do not, and yt-dlp then reports no
    impersonate target as available.
    """
    try:
        import curl_cffi
        return str(curl_cffi.__version__)
    except Exception as exc:  # ImportError, or its native library failing to load
        _log("curl_cffi is not usable: %r" % (exc,))
        return ""


def loaded_from():
    """Where yt-dlp is imported from: the zipapp path, or "bundled"."""
    return _loaded_path or "bundled"


# --- hooks into yt-dlp ------------------------------------------------------------------------

def _patch(yt_dlp):
    """Gives every YoutubeDL object and child process created during a call to that call."""
    from yt_dlp import YoutubeDL
    from yt_dlp.utils import Popen

    if not getattr(YoutubeDL, "_alo_patched", False):
        init = YoutubeDL.__init__

        def __init__(self, *args, **kwargs):
            init(self, *args, **kwargs)
            call = getattr(_local, "call", None)
            if call is not None:
                call.attach(self)

        YoutubeDL.__init__ = __init__
        YoutubeDL._alo_patched = True

    if not getattr(Popen, "_alo_patched", False):
        popen_init = Popen.__init__

        def popen__init__(self, *args, **kwargs):
            call = getattr(_local, "call", None)
            if call is not None and call.cancelled:
                raise KeyboardInterrupt
            popen_init(self, *args, **kwargs)
            if call is not None:
                call.procs.add(self)

        Popen.__init__ = popen__init__
        Popen._alo_patched = True


class _Call:
    def __init__(self, call_id, callback, collect_out):
        self.id = call_id
        self.callback = callback
        self.thread = threading.get_ident()
        self.cancelled = False
        self.running = False
        self.registered = False
        self.procs = set()
        self._out = [] if collect_out else None
        self._err = []
        self._err_size = 0
        self.out = alo_streams.LineWriter(self._on_out)
        self.err = alo_streams.LineWriter(self._on_err)

    def _on_out(self, line):
        if self._out is not None:
            self._out.append(line)
        if self.callback is not None:
            self.callback.onLine("out", line)

    def _on_err(self, line):
        if self._err_size < _ERR_LIMIT:
            self._err.append(line)
            self._err_size += len(line) + 1
        if self.callback is not None:
            self.callback.onLine("err", line)

    def out_text(self):
        return "\n".join(self._out or [])

    def err_text(self):
        return "\n".join(self._err)

    def attach(self, ydl):
        files = ydl._out_files
        router_out, router_err = alo_streams.install()

        def mine(stream):
            if stream is router_err or stream is sys.__stderr__:
                return self.err
            if stream is router_out or stream is sys.__stdout__:
                return self.out
            return stream

        for name in ("out", "error", "screen"):
            if hasattr(files, name):
                setattr(files, name, mine(getattr(files, name)))
        if hasattr(files, "console"):
            files.console = None
        ydl.add_progress_hook(self.progress_hook)
        if hasattr(ydl, "add_postprocessor_hook"):
            ydl.add_postprocessor_hook(self.check_cancelled)

    def check_cancelled(self, _status=None):
        if self.cancelled:
            from yt_dlp.utils import DownloadCancelled
            raise DownloadCancelled("Canceled")

    def progress_hook(self, d):
        self.check_cancelled()
        if self.callback is None or d.get("status") != "downloading":
            return
        done = d.get("downloaded_bytes")
        total = d.get("total_bytes") or d.get("total_bytes_estimate")
        percent = -1.0
        if done is not None and total:
            percent = 100.0 * done / total
        elif d.get("fragment_count"):
            percent = 100.0 * (d.get("fragment_index") or 0) / d["fragment_count"]
        eta = d.get("eta")
        speed = d.get("speed")
        self.callback.onProgress(
            float(max(0.0, min(100.0, percent))) if percent >= 0 else -1.0,
            int(eta) if eta is not None else -1,
            float(speed) if speed is not None else -1.0,
        )


# --- running ---------------------------------------------------------------------------------

def run(call_id, args, callback=None, collect_out=False, update_dir=None):
    """Runs yt-dlp with ``args`` (command line without the program name).

    Returns ``[exit_code, stdout_text, stderr_text, cancelled]``; stdout is only collected
    with ``collect_out`` (e.g. for --dump-single-json), otherwise it goes to the callback.
    """
    call = _Call(str(call_id), callback, bool(collect_out))
    code = 130
    try:
        try:
            with _lock:
                yt_dlp = _load(update_dir)
                _register(call)
            _local.call = call
            if not call.cancelled:
                code = _main(yt_dlp, call, [str(a) for a in args])
        except KeyboardInterrupt:  # cancel() arrived outside yt-dlp's own handling
            code = 130
    finally:
        # A KeyboardInterrupt queued by cancel() may still fire until _finish has run.
        while True:
            try:
                _finish(call)
                break
            except KeyboardInterrupt:
                pass
    return [int(code), call.out_text(), call.err_text(), bool(call.cancelled)]


def _register(call):
    global _active
    _active += 1
    call.registered = True
    _calls[call.id] = call
    if call.id in _cancelled_early:
        _cancelled_early.discard(call.id)
        call.cancelled = True
    call.running = not call.cancelled


def _finish(call):
    global _active
    _local.call = None
    with _lock:
        call.running = False
        # Drop a KeyboardInterrupt that cancel() queued but that was not raised yet.
        ctypes.pythonapi.PyThreadState_SetAsyncExc(ctypes.c_ulong(call.thread), None)
        if call.registered:
            call.registered = False
            _calls.pop(call.id, None)
            _active -= 1
    for proc in list(call.procs):
        if proc.poll() is None:
            _kill(proc)


def _main(yt_dlp, call, argv):
    with alo_streams.route(call.out, call.err):
        try:
            yt_dlp.main(argv)
            return 0
        except SystemExit as exc:
            if exc.code is None:
                return 0
            if isinstance(exc.code, int):
                return exc.code
            call.err.write(str(exc.code).strip() + "\n")
            return 1
        except KeyboardInterrupt:
            call.err.write("ERROR: Interrupted by user\n")
            return 130
        except Exception as exc:  # report instead of crashing the JVM thread
            call.err.write("ERROR: [alo] %s: %s\n" % (type(exc).__name__, exc))
            return 1


def cancel(call_id):
    """Stops a running ``run`` call (or one about to start). True when it was running."""
    call_id = str(call_id)
    with _lock:
        call = _calls.get(call_id)
        if call is None:
            _cancelled_early.add(call_id)
            return False
        call.cancelled = True
        procs = list(call.procs)
        if call.running:
            ctypes.pythonapi.PyThreadState_SetAsyncExc(ctypes.c_ulong(call.thread), ctypes.py_object(KeyboardInterrupt))
    for proc in procs:
        _kill(proc)
    return True


def forget(call_id):
    """Drops a cancel request for a call that never started."""
    with _lock:
        _cancelled_early.discard(str(call_id))


def _kill(proc):
    try:
        proc.kill()
    except Exception:
        pass


# --- diagnostics -----------------------------------------------------------------------------

def self_check(qjs_path=None, update_dir=None):
    """Checks what YouTube needs: the EJS challenge scripts and the QuickJS binary.

    Returns an empty string when fine, otherwise the problems found.
    """
    problems = []
    try:
        _load(update_dir)
        import yt_dlp_ejs.yt.solver as solver
        if not solver.core() or not solver.lib():
            problems.append("yt-dlp-ejs scripts are empty")
    except Exception as exc:
        problems.append("yt-dlp-ejs: %r" % (exc,))
    if qjs_path:
        import subprocess
        script = tempfile.NamedTemporaryFile("w", suffix=".js", delete=False)
        try:
            script.write("console.log(6 * 7);\n")
            script.close()
            proc = subprocess.run([qjs_path, "--script", script.name], capture_output=True, text=True, timeout=60)
            if proc.returncode != 0 or proc.stdout.strip() != "42":
                problems.append("QuickJS: exit %s, out %r, err %r" % (proc.returncode, proc.stdout, proc.stderr))
        except Exception as exc:
            problems.append("QuickJS: %r" % (exc,))
        finally:
            _remove(script.name)
    return "\n".join(problems)
