"""Prints a catalog.txt line for an image, so swsflash.py accepts it.

usage: make_catalog_line.py IMAGE VERSION
"""
import hashlib
import sys
from pathlib import Path

image = Path(sys.argv[1])
data = image.read_bytes()
print(f"retrowatch {sys.argv[2]} {len(data)} {hashlib.sha256(data).hexdigest()} {image}")
