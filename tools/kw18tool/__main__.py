"""Entry point: python -m kw18tool [watch address]"""
import asyncio
import sys

from .cli import main

sys.exit(asyncio.run(main()))
