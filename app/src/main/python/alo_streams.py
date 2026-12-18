"""Per-thread routing of sys.stdout / sys.stderr for the engines running inside Chaquopy.

yt-dlp and gallery-dl print to ``sys.stdout`` / ``sys.stderr``. Several downloads run at
the same time on different threads, so replacing the global streams for one run would mix
their output. Instead the global streams are replaced once by routers that send each write
to the writers registered for the calling thread (see :func:`route`), and everything else
to the original stream (Chaquopy forwards that to logcat).
"""

import io
import sys
import threading

_routes = {}
_lock = threading.Lock()


class LineWriter(io.TextIOBase):
    """Splits written text into lines and hands each non-blank line to ``sink(line)``.

    Thread safe: yt-dlp writes from worker threads too (concurrent fragment downloads).
    """

    def __init__(self, sink):
        self._sink = sink
        self._buf = ""
        self._lock = threading.Lock()

    def writable(self):
        return True

    def isatty(self):
        return False

    def write(self, text):
        if not isinstance(text, str):
            text = text.decode("utf-8", "replace")
        lines = []
        with self._lock:
            self._buf += text
            while True:
                idx = min((i for i in (self._buf.find("\n"), self._buf.find("\r")) if i >= 0), default=-1)
                if idx < 0:
                    break
                line, self._buf = self._buf[:idx], self._buf[idx + 1:]
                if line.strip():
                    lines.append(line)
        # Outside the lock: the sink may call into Java.
        for line in lines:
            self._sink(line)
        return len(text)

    def flush(self):
        with self._lock:
            rest, self._buf = self._buf, ""
        if rest.strip():
            self._sink(rest)


class _Router(io.TextIOBase):
    def __init__(self, index, fallback):
        self._index = index
        self.fallback = fallback

    def _target(self):
        streams = _routes.get(threading.get_ident())
        return streams[self._index] if streams else self.fallback

    def writable(self):
        return True

    def isatty(self):
        return False

    def write(self, text):
        target = self._target()
        if target is None:
            return len(text)
        return target.write(text)

    def flush(self):
        target = self._target()
        if target is not None:
            target.flush()


def install():
    """Replaces sys.stdout / sys.stderr with routers (once). Returns them."""
    with _lock:
        if not isinstance(sys.stdout, _Router):
            sys.stdout = _Router(0, sys.stdout)
        if not isinstance(sys.stderr, _Router):
            sys.stderr = _Router(1, sys.stderr)
    return sys.stdout, sys.stderr


class route:
    """Context manager: while active, this thread's prints go to ``out`` / ``err``."""

    def __init__(self, out, err):
        self._streams = (out, err)

    def __enter__(self):
        install()
        self._ident = threading.get_ident()
        self._saved = _routes.get(self._ident)
        _routes[self._ident] = self._streams
        return self

    def __exit__(self, *exc):
        for stream in self._streams:
            try:
                stream.flush()
            except Exception:
                pass
        if self._saved is None:
            _routes.pop(self._ident, None)
        else:
            _routes[self._ident] = self._saved
        return False
