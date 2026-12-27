"""Compares the engines' in-app update files with the copies bundled in the APK."""

import importlib.machinery
import importlib.util
import re
import sys


def parse(text):
    """The numbers of a version: "2026.12.12.232956" (a nightly) is newer than "2026.12.12"."""
    return tuple(int(n) for n in re.findall(r"\d+", text or ""))


def bundled(package, update_dir):
    """Version of the copy of ``package`` outside ``update_dir``, or None when it cannot be read.

    Only its version.py runs: importing the package would load the copy we may not want.
    """
    try:
        paths = [p for p in sys.path if not (update_dir and p.startswith(update_dir))]
        find = importlib.machinery.PathFinder.find_spec
        spec = find(package + ".version", find(package, paths).submodule_search_locations)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        return module.__version__
    except Exception:
        return None


def is_outdated(update, bundled_version):
    """True when an app update brought the same or a newer version than the ``update`` file's."""
    ours, theirs = parse(bundled_version), parse(update)
    return bool(ours and theirs) and theirs <= ours
