#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Restore build inputs, verifying every file against the Orange 108 manifest."""
import argparse
import hashlib
import json
from pathlib import Path
import tempfile
import time
import urllib.request

ROOT = Path(__file__).resolve().parents[1]
MANIFEST = ROOT / "tools/assets.json"


def valid(path, spec):
    if not path.is_file() or path.stat().st_size != spec["size"]:
        return False
    digest = hashlib.sha256()
    with path.open("rb") as data:
        for block in iter(lambda: data.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest() == spec["sha256"]


def prepare(name, spec, offline):
    target = ROOT / name
    if ROOT not in target.resolve().parents or not spec["url"].startswith("https://"):
        raise ValueError("Invalid path or URL in asset manifest")
    if valid(target, spec):
        print("Verified", name)
        return
    if offline or target.exists():
        raise SystemExit(f"Missing or unexpected file: {name}. Inspect it before replacing it.")
    target.parent.mkdir(parents=True, exist_ok=True)
    print("Fetching", name, flush=True)
    for attempt in range(3):
        with tempfile.TemporaryDirectory(dir=target.parent) as tmp:
            candidate = Path(tmp) / "asset"
            try:
                req = urllib.request.Request(spec["url"], headers={"User-Agent": "Orange-build/108"})
                with urllib.request.urlopen(req, timeout=120) as response, candidate.open("wb") as out:
                    while True:
                        block = response.read(1024 * 1024)
                        if not block:
                            break
                        out.write(block)
                        if out.tell() > spec["size"]:
                            raise ValueError(f"Unexpected file size for {name}")
                if not valid(candidate, spec):
                    raise OSError(f"SHA-256 mismatch for {name}")
                candidate.replace(target)
                return
            except OSError:
                if attempt == 2:
                    raise
                time.sleep(2 ** attempt)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--check", action="store_true", help="Only check files already on disk")
    args = parser.parse_args()
    for entry, metadata in json.loads(MANIFEST.read_text(encoding="utf-8")).items():
        prepare(entry, metadata, args.check)
    print("All four build assets verified.")
