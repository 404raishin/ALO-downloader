"""Lists what gallery-dl would download for a link, without downloading anything.

Used by ALO's media picker. It runs gallery-dl's ``-j`` (JSON) mode with the arguments it is
given and forwards every printed line to the same kind of Java callback as
``alo_gallerydl.run``. It shares that module's lock, so it never runs at the same time as a
download inside the single embedded interpreter.
"""

import logging
import sys
import threading

import alo_gallerydl as base

BUSY = -2


def _redirect_data_job(job_module, out):
    """Makes gallery-dl's DataJob print to ``out``.

    DataJob's ``file`` parameter defaults to the ``sys.stdout`` of the moment gallery-dl was
    imported, so replacing ``sys.stdout`` afterwards is not enough. Returns the original
    ``__init__`` so it can be put back.
    """
    cls = job_module.DataJob
    original = cls.__init__

    def __init__(self, *args, **kwargs):
        original(self, *args, **kwargs)
        if getattr(self, "file", None) is not None:
            self.file = out

    cls.__init__ = __init__
    return original


def list_items(args, callback, wheel_dir=None, wait_seconds=5.0):
    """Runs ``gallery-dl <args>`` (args should contain ``-j``). Returns the exit code, or
    ``BUSY`` when a download holds the interpreter for longer than ``wait_seconds``."""
    if not base._lock.acquire(timeout=float(wait_seconds)):
        return BUSY
    try:
        base._use_updated_wheel(wheel_dir)
        import gallery_dl
        from gallery_dl import config, job

        callback.onThread(threading.get_ident())
        saved = sys.argv, sys.stdout, sys.stderr
        out = base._LineWriter(callback, "out")
        err = base._LineWriter(callback, "err")
        original_init = _redirect_data_job(job, out)
        sys.argv = ["gallery-dl"] + [str(a) for a in args]
        sys.stdout, sys.stderr = out, err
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
            job.DataJob.__init__ = original_init
            out.flush()
            err.flush()
            sys.argv, sys.stdout, sys.stderr = saved
        return int(code or 0)
    finally:
        base._lock.release()
