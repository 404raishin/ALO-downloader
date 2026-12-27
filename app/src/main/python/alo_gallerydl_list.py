"""Lists what gallery-dl would download for a link, without downloading anything.

Used by ALO's media picker. It runs gallery-dl's ``-j`` (JSON) mode with the arguments it is
given and forwards every printed line to the same kind of Java callback as
``alo_gallerydl.run``. It shares that module's lock, so it never runs at the same time as a
download inside the single embedded interpreter.
"""

import contextlib

import alo_gallerydl as base

BUSY = base.BUSY


@contextlib.contextmanager
def _data_job_prints_to(out):
    """Makes gallery-dl's DataJob print to ``out``.

    DataJob's ``file`` parameter defaults to the ``sys.stdout`` of the moment gallery-dl was
    imported, so replacing ``sys.stdout`` afterwards is not enough.
    """
    from gallery_dl import job

    original = job.DataJob.__init__

    def __init__(self, *args, **kwargs):
        original(self, *args, **kwargs)
        if getattr(self, "file", None) is not None:
            self.file = out

    job.DataJob.__init__ = __init__
    try:
        yield
    finally:
        job.DataJob.__init__ = original
        out.flush()


def list_items(args, callback, wheel_dir=None, wait_seconds=5.0):
    """Runs ``gallery-dl <args>`` (args should contain ``-j``). Returns the exit code, or
    ``BUSY`` when a download holds the interpreter for longer than ``wait_seconds``."""
    return base.execute(args, callback, wheel_dir, wait_seconds, _data_job_prints_to)
