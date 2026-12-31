#!/usr/bin/env python3
"""Stops a Windows release that ALO would not offer, or that would hide the phone's releases.
Usage: check_windows_release.py TAG < releases.json   (GitHub's list, newest first)"""
import json
import re
import sys

import check_release

PREFIX = "windows-"
# Phones already installed read only this many releases (UPDATE_FEED in app/build.gradle.kts).
PHONE_READS = 20


def problem(tag, releases):
    if not tag.startswith(PREFIX):
        return f"'{tag}' must look like windows-v1.2.3 or windows-v1.2.3-beta.4"
    tags = [r["tag_name"] for r in releases if not r["draft"]]
    windows = [t.removeprefix(PREFIX) for t in tags if t.startswith(PREFIX)]
    wrong = check_release.problem(tag.removeprefix(PREFIX), windows)
    if wrong:
        return wrong
    numbers = re.fullmatch(r"v\d+\.\d+\.(\d+)(?:-beta\.(\d+))?", tag.removeprefix(PREFIX))
    if int(numbers[1]) > 64 or int(numbers[2] or 0) > 998:
        return f"{tag}: an installer's version holds at most .64 and beta.998"
    phone = max((t for t in tags if check_release.order(t)), key=check_release.order, default=None)
    if phone and tags.index(phone) + 1 >= PHONE_READS:
        return (f"with this release phones would no longer find {phone}, because they read only the newest "
                f"{PHONE_READS} releases: delete old Windows betas or publish a phone version first")
    return None


if __name__ == "__main__":
    error = problem(sys.argv[1], json.load(sys.stdin))
    if error:
        sys.exit(f"::error::{error}")
