"""Template for a language-pack configuration.

Copy to tools/packs/<locale>.py, fill in the metadata/patterns, add a matching
locale column to tools/translations.csv, then run:

    python tools/build_pack.py

Use real newlines/tabs inside quoted table cells (no escape sequences). Empty
cells fall back to English. Conflicting duplicate keys fail the build.
"""
from __future__ import annotations

import re

LOCALE = "xx_XX"                 # e.g. fr, de, ja, pt_BR
NAME = "Language name in its own language"
VERSION = "0.1.0"
DESCRIPTION = "Language pack for Ghidra"
# Optional target-script hint used to detect already-translated text.
# Common values: han, kana, hangul, cyrillic, arabic, hebrew, devanagari, thai, greek.
# If omitted, it is inferred from LOCALE for common languages.
# SCRIPT = "cyrillic"

# Optional templates for Ghidra's dynamic "(for row type: X)" column headers.
# If omitted, base column names are translated and the original English suffix is kept.
# ROW_TYPE_FORMAT = "{0} (type de ligne : {1})"
# ROW_TYPE_ONLY_FORMAT = "(type de ligne : {0})"

# Regex rules for dynamic messages. {0} refers to the first capture group, {1}
# to the second, and so on. Use raw strings.
PATTERNS = [
    # (r"^Could not open (.+)$", "Impossible d'ouvrir : {0}"),
]

# Exact strings that must never be translated (product names, technical tokens).
IGNORE = [
    "Ghidra",
    "PCode",
    "Sleigh",
]

# Regexes that must never be translated (paths, hex literals, identifiers, ...).
IGNORE_PATTERNS = [
    r"^0x[0-9a-fA-F]+$",
    r"^https?://.*$",
]
