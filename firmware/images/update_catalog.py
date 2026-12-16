"""Fills in the size and SHA-256 of every image listed in catalog.txt.

The app downloads catalog.txt, then each image it lists, and refuses an
image whose size or hash doesn't match. Run this after adding or replacing
an image (a pack.py output, identity left blank: the app fills it in).

Usage: python update_catalog.py
"""

import hashlib
import pathlib

HERE = pathlib.Path(__file__).resolve().parent
ROOT = HERE.parent.parent
CATALOG = HERE / "catalog.txt"


def main():
    lines = []
    for line in CATALOG.read_text(encoding="utf-8").splitlines():
        if not line.strip() or line.startswith("#"):
            lines.append(line)
            continue
        kind, version, _size, _sha, path = line.split()
        data = (ROOT / path).read_bytes()
        sha = hashlib.sha256(data).hexdigest()
        lines.append(f"{kind} {version} {len(data)} {sha} {path}")
        print(f"{kind:10} {version:>5} {len(data):7} bytes  {path}")
    CATALOG.write_text("\n".join(lines) + "\n", encoding="utf-8", newline="\n")


if __name__ == "__main__":
    main()
