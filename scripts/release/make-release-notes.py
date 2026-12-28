#!/usr/bin/env python3
"""Use the signed APK's update.json as the single source for the Releases API."""
import json
import sys
from pathlib import Path

manifest_path, tag = sys.argv[1:]
raw = Path(manifest_path).read_bytes()
manifest = json.loads(raw)
marker = "<!-- hipda-update:"
if len(raw) > 64 * 1024 or tag != "v" + manifest["versionName"] or marker in manifest["notes"]:
    sys.exit("Invalid manifest size, release tag or reserved marker in release notes")
metadata = {key: manifest[key] for key in ("versionCode", "minSdk", "sha256", "size")}
print(manifest["notes"])
print()
print(marker + json.dumps(metadata, separators=(",", ":")) + " -->")
