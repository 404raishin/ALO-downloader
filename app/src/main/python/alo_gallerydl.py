"""Bridge between ALO (Kotlin, via Chaquopy) and gallery-dl.

gallery-dl keeps global state (config, logging, sys.argv), so runs are serialised with a
lock. Output is forwarded line by line to a Java callback object with three methods:
``onThread(int)``, ``onLine(str stream, str line)`` and ``isCanceled()``.
"""

import contextlib
import ctypes
import logging
import os
import sys
import threading
import time

import alo_streams
import alo_versions

BUSY = -2
CANCELED = 130

# TODO: run gallery-dl in a separate Python sub-interpreter/process to allow parallel jobs.
_lock = threading.Lock()
_state = threading.Lock()
_running = None  # thread inside gallery-dl, the only one cancel() may interrupt


def _wheel_version(name):
    return name.split("-")[1]


def _wheels(wheel_dir):
    """In-app updated wheels, newest first."""
    if not wheel_dir or not os.path.isdir(wheel_dir):
        return []
    names = [f for f in os.listdir(wheel_dir) if f.startswith("gallery_dl-") and f.endswith(".whl")]
    return sorted(names, key=lambda n: alo_versions.parse(_wheel_version(n)), reverse=True)


def _paths(wheel_dir):
    return [p for p in sys.path if p.startswith(wheel_dir)]


def _use_updated_wheel(wheel_dir):
    """Puts an in-app updated gallery-dl wheel in front of the bundled copy (or removes it).

    Call with ``_lock`` held: it swaps modules a run may be using.
    """
    if not wheel_dir:
        return
    wheels = _wheels(wheel_dir)
    if wheels:
        bundled = alo_versions.bundled("gallery_dl", wheel_dir)
        for name in [w for w in wheels if alo_versions.is_outdated(_wheel_version(w), bundled)]:
            wheels.remove(name)
            with contextlib.suppress(OSError):
                os.remove(os.path.join(wheel_dir, name))
    wanted = [os.path.join(wheel_dir, wheels[0])] if wheels else []
    if _paths(wheel_dir) == wanted:
        return
    sys.path[:] = wanted + [p for p in sys.path if not p.startswith(wheel_dir)]
    # Forget the old modules so the next import picks up the new location.
    for name in [m for m in sys.modules if m == "gallery_dl" or m.startswith("gallery_dl.")]:
        del sys.modules[name]


def version(wheel_dir=None):
    # Waits for a running download only when the copy in use has to change.
    if wheel_dir and [os.path.basename(p) for p in _paths(wheel_dir)] != _wheels(wheel_dir)[:1]:
        with _lock:
            _use_updated_wheel(wheel_dir)
    from gallery_dl import version as v
    return v.__version__


def run(args, callback, wheel_dir=None):
    """Runs gallery-dl with ``args`` (list of str). Returns gallery-dl's exit code."""
    return execute(args, callback, wheel_dir)


def execute(args, callback, wheel_dir=None, wait_seconds=None, around=None):
    """Runs gallery-dl once no other run is active.

    Returns its exit code, ``CANCELED``, or ``BUSY`` after waiting ``wait_seconds``.
    ``around(out)`` may give a context manager to run gallery-dl in.
    """
    deadline = None if wait_seconds is None else time.monotonic() + float(wait_seconds)
    # A canceled run must not sit in the queue and start later.
    while not _lock.acquire(timeout=0.25):
        if callback.isCanceled():
            return CANCELED
        if deadline is not None and time.monotonic() >= deadline:
            return BUSY
    try:
        try:
            _begin()
            callback.onThread(threading.get_ident())
            # Asked after onThread: a cancel is seen here or interrupts this thread.
            if callback.isCanceled():
                return CANCELED
            _use_updated_wheel(wheel_dir)
            return _main(args, callback, around)
        except KeyboardInterrupt:
            return CANCELED
        finally:
            # A KeyboardInterrupt queued by cancel() may still fire until _end has dropped it.
            while True:
                try:
                    _end()
                    break
                except KeyboardInterrupt:
                    pass
    finally:
        _lock.release()


def _begin():
    global _running
    with _state:
        _running = threading.get_ident()


def _end():
    global _running
    with _state:
        ctypes.pythonapi.PyThreadState_SetAsyncExc(ctypes.c_ulong(threading.get_ident()), None)
        _running = None


def _main(args, callback, around):
    import gallery_dl
    from gallery_dl import config

    saved_argv = sys.argv
    out = alo_streams.LineWriter(lambda line: callback.onLine("out", line))
    err = alo_streams.LineWriter(lambda line: callback.onLine("err", line))
    # Output is routed per thread, so yt-dlp downloads running at the same time keep theirs.
    with alo_streams.route(out, err), (around(out) if around else contextlib.nullcontext()):
        root = logging.getLogger()
        for handler in list(root.handlers):
            root.removeHandler(handler)
        try:
            sys.argv = ["gallery-dl"] + [str(a) for a in args]
            config.clear()
            code = gallery_dl.main()
        except KeyboardInterrupt:
            code = CANCELED
        except SystemExit as exc:
            code = exc.code if isinstance(exc.code, int) else 1
            if not isinstance(exc.code, int) and exc.code:
                err.write(str(exc.code) + "\n")
        except Exception as exc:  # report instead of crashing the JVM thread
            err.write("[gallery-dl][error] %s: %s\n" % (type(exc).__name__, exc))
            code = 1
        finally:
            sys.argv = saved_argv
    return int(code or 0)


def cancel(thread_id):
    """Interrupts a running ``execute`` call by raising KeyboardInterrupt in its thread."""
    with _state:
        if _running == thread_id:
            ctypes.pythonapi.PyThreadState_SetAsyncExc(ctypes.c_ulong(thread_id), ctypes.py_object(KeyboardInterrupt))
