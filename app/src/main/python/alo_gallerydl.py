"""Bridge between ALO (Kotlin, via Chaquopy) and gallery-dl.

gallery-dl keeps global state (config, logging, sys.argv), so runs are serialised with a
lock. Output is forwarded line by line to a Java callback object with two methods:
``onThread(int)`` and ``onLine(str stream, str line)``.
"""

import ctypes
import logging
import os
import sys
import threading

import alo_streams

# TODO: run gallery-dl in a separate Python sub-interpreter/process to allow parallel jobs.
_lock = threading.Lock()


def _use_updated_wheel(wheel_dir):
    """Puts an in-app updated gallery-dl wheel in front of the bundled copy (or removes it)."""
    if not wheel_dir:
        return
    wheels = []
    if os.path.isdir(wheel_dir):
        wheels = sorted(f for f in os.listdir(wheel_dir) if f.startswith("gallery_dl-") and f.endswith(".whl"))
    wanted = [os.path.join(wheel_dir, wheels[-1])] if wheels else []
    current = [p for p in sys.path if p.startswith(wheel_dir)]
    if current == wanted:
        return
    sys.path[:] = wanted + [p for p in sys.path if not p.startswith(wheel_dir)]
    # Forget the old modules so the next import picks up the new location.
    for name in [m for m in sys.modules if m == "gallery_dl" or m.startswith("gallery_dl.")]:
        del sys.modules[name]


def version(wheel_dir=None):
    _use_updated_wheel(wheel_dir)
    from gallery_dl import version as v
    return v.__version__


def run(args, callback, wheel_dir=None):
    """Runs gallery-dl with ``args`` (list of str). Returns gallery-dl's exit code."""
    with _lock:
        _use_updated_wheel(wheel_dir)
        import gallery_dl
        from gallery_dl import config

        callback.onThread(threading.get_ident())
        saved_argv = sys.argv
        out = alo_streams.LineWriter(lambda line: callback.onLine("out", line))
        err = alo_streams.LineWriter(lambda line: callback.onLine("err", line))
        sys.argv = ["gallery-dl"] + [str(a) for a in args]
        # Output is routed per thread, so yt-dlp downloads running at the same time keep theirs.
        routing = alo_streams.route(out, err)
        routing.__enter__()
        root = logging.getLogger()
        for handler in list(root.handlers):
            root.removeHandler(handler)
        try:
            config.clear()
            code = gallery_dl.main()
        except KeyboardInterrupt:
            code = 130
        except SystemExit as exc:
            code = exc.code if isinstance(exc.code, int) else 1
            if not isinstance(exc.code, int) and exc.code:
                err.write(str(exc.code) + "\n")
        except Exception as exc:  # report instead of crashing the JVM thread
            err.write("[gallery-dl][error] %s: %s\n" % (type(exc).__name__, exc))
            code = 1
        finally:
            routing.__exit__(None, None, None)
            sys.argv = saved_argv
        return int(code or 0)


def cancel(thread_id):
    """Interrupts a running ``run`` call by raising KeyboardInterrupt in its thread."""
    ctypes.pythonapi.PyThreadState_SetAsyncExc(ctypes.c_ulong(thread_id), ctypes.py_object(KeyboardInterrupt))
