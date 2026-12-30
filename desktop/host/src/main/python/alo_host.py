"""Runs the phone's bridge scripts (app/src/main/python) in a process of their own for Windows.

One JSON object per line. ALO sends ``{"op": name, "args": {...}}``, reads any number of
``{"line": [stream, text]}`` and ``{"progress": [percent, eta, speed]}``, and then one
``{"result": value}`` or ``{"error": text}``. ``{"op": "cancel"}`` interrupts the running op.
End of input means ALO is gone, so the process ends too.
"""

import gc
import importlib.metadata
import json
import os
import queue
import sys
import threading

import certifi

# The programs the engines start inherit 0, 1 and 2: they must not read or write the protocol.
_requests = os.fdopen(os.dup(0), "rb")
_answers = os.fdopen(os.dup(1), "wb")
_nul = os.open(os.devnull, os.O_RDONLY)
os.dup2(_nul, 0)
os.close(_nul)
os.dup2(2, 1)

_write_lock = threading.Lock()


def _send(**message):
    # ASCII, so a lone surrogate from a broken file name cannot stop the answer.
    data = json.dumps(message).encode("ascii") + b"\n"
    with _write_lock:
        _answers.write(data)
        _answers.flush()


class _Callback:
    """What the bridge scripts expect of their Java callbacks."""

    def __init__(self):
        self.thread = None
        self.canceled = False

    def onThread(self, ident):
        self.thread = ident

    def isCanceled(self):
        return self.canceled

    def onLine(self, stream, line):
        _send(line=[stream, line])

    def onProgress(self, percent, eta, speed):
        _send(progress=[percent, eta, speed])


_CALL = "run"
_lock = threading.Lock()
_current = None  # (op, callback) while one runs


def _ytdlp_run(callback, args, collect, update_dir):
    import alo_ytdlp
    return alo_ytdlp.run(_CALL, args, callback, collect, update_dir)


def _ytdlp_version(callback, update_dir):
    import alo_ytdlp
    return {"version": alo_ytdlp.version(update_dir), "from": alo_ytdlp.loaded_from()}


def _curl_cffi_version(callback):
    import alo_ytdlp
    return alo_ytdlp.curl_cffi_version()


def _ytdlp_check(callback, js_runtime, update_dir):
    import alo_ytdlp
    return alo_ytdlp.self_check(js_runtime, update_dir)


def _gallerydl_run(callback, args, wheel_dir):
    import alo_gallerydl
    return alo_gallerydl.run(args, callback, wheel_dir)


def _gallerydl_list(callback, args, wheel_dir):
    import alo_gallerydl_list
    return alo_gallerydl_list.list_items(args, callback, wheel_dir)


def _gallerydl_version(callback, wheel_dir):
    import alo_gallerydl
    return alo_gallerydl.version(wheel_dir)


_OPS = {
    "ytdlp.run": _ytdlp_run,
    "ytdlp.version": _ytdlp_version,
    "ytdlp.check": _ytdlp_check,
    "curl_cffi.version": _curl_cffi_version,
    "gallerydl.run": _gallerydl_run,
    "gallerydl.list": _gallerydl_list,
    "gallerydl.version": _gallerydl_version,
}


def _cancel():
    with _lock:
        if _current is None:
            return
        op, callback = _current
        callback.canceled = True
        if op == "ytdlp.run":
            import alo_ytdlp
            alo_ytdlp.cancel(_CALL)
        elif callback.thread is not None:
            import alo_gallerydl
            alo_gallerydl.cancel(callback.thread)


def _read(ops):
    for line in _requests:
        request = json.loads(line)
        if request["op"] == "cancel":
            _cancel()
        else:
            ops.put(request)
    _cancel()
    os._exit(0)


def _close_update_files():
    """Lets go of an in-app update's zip after an op: Windows does not delete open files."""
    importlib.metadata.MetadataPathFinder.invalidate_caches()
    gc.collect()


def _shorten_certificate_path():
    """libcurl opens the file by its name in the PC's old code page, which may lack letters of
    the Windows user's name; seen from here the path has none of those."""
    path = certifi.where()
    if not path.isascii():
        path = os.path.relpath(path)
        certifi.where = lambda: path


def main():
    global _current
    sys.path[:0] = [os.path.dirname(os.path.abspath(__file__))] + sys.argv[1:]
    _shorten_certificate_path()
    ops = queue.Queue()
    threading.Thread(target=_read, args=(ops,), daemon=True).start()
    while True:
        request = ops.get()
        callback = _Callback()
        with _lock:
            _current = (request["op"], callback)
        try:
            answer = {"result": _OPS[request["op"]](callback, **request.get("args", {}))}
        except BaseException as exc:
            answer = {"error": "%s: %s" % (type(exc).__name__, exc)}
        with _lock:
            _current = None
        _close_update_files()
        sys.stdout.flush()
        sys.stderr.flush()
        _send(**answer)


if __name__ == "__main__":
    main()
