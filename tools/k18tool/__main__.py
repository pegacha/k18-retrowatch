"""Entry point: python -m k18tool [watch address]"""
import asyncio
import sys

from .cli import main

sys.exit(asyncio.run(main()))
