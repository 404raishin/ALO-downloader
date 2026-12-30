"""Saves the pictures in a CI log: python3 tools/shots.py job.log folder [regex]"""
import base64
import pathlib
import re
import sys

log, folder = sys.argv[1], pathlib.Path(sys.argv[2])
wanted = re.compile(sys.argv[3] if len(sys.argv) > 3 else "")
folder.mkdir(parents=True, exist_ok=True)
count = 0
for line in open(log, encoding="utf-8", errors="replace"):
    found = re.search(r"SHOT (\S+) ([A-Za-z0-9+/=]+)", line)
    if found and wanted.search(found[1]):
        data = base64.b64decode(found[2])
        (folder / (found[1] + (".png" if data[:4] == b"\x89PNG" else ".jpg"))).write_bytes(data)
        count += 1
print(count, "pictures")
