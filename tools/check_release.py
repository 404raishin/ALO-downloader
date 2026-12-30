#!/usr/bin/env python3
"""Stops a release the phone could not install or ALO would not offer: a tag that is malformed,
taken or not newer than the published ones. Usage: check_release.py TAG < releases.json"""
import json
import re
import sys

TAG = re.compile(r"v(\d+)\.(\d+)\.(\d+)(?:-beta\.(\d+))?")


def order(tag):
    match = TAG.fullmatch(tag)
    return match and tuple(int(part) if part else 999 for part in match.groups())


def problem(tag, published):
    if not order(tag):
        return f"'{tag}' must look like v1.2.3 or v1.2.3-beta.4, without spaces"
    newest = max((t for t in published if order(t)), key=order, default=None)
    if newest and order(tag) <= order(newest):
        return f"{tag} is not newer than {newest}, so it could not be installed over it"
    return None


if __name__ == "__main__":
    error = problem(sys.argv[1], [r["tag_name"] for r in json.load(sys.stdin)])
    if error:
        sys.exit(f"::error::{error}")
