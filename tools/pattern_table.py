#!/usr/bin/env python3
"""Read and validate the unified multi-language dynamic pattern table.

The canonical source for dynamic message/header patterns is
``tools/pattern_templates.csv`` (RFC 4180 CSV, UTF-8, all fields quoted).  The
first column is the English regex (placeholders are capture groups); each locale
column contains the replacement string where ``{0}`` refers to capture group 1,
``{1}`` to capture group 2, and so on.  Empty cells skip the pattern for that
locale.  Add a new language by adding a locale column here and in
``tools/translations.csv``.

    python tools/pattern_table.py check
"""
from __future__ import annotations

import argparse
import csv
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TABLE = ROOT / "tools" / "pattern_templates.csv"
SOURCE_COLUMN = "Pattern"
_GROUP_REF = re.compile(r"\{(\d+)\}")


def read_patterns(path: Path = TABLE) -> list[tuple[str, dict[str, str]]]:
    """Return ordered [(regex, {locale: replacement})] with validation."""
    if not path.is_file():
        raise SystemExit(f"pattern table not found: {path}")
    columns: list[str] | None = None
    rows: list[tuple[str, dict[str, str]]] = []
    seen: dict[str, int] = {}
    try:
        with path.open("r", encoding="utf-8-sig", newline="") as f:
            reader = csv.reader(f, strict=True)
            for row in reader:
                line_no = reader.line_num
                if not row or all(cell == "" for cell in row):
                    continue
                if columns is None:
                    if row[0] != SOURCE_COLUMN:
                        raise SystemExit(
                            f"{path}:{line_no}: expected first column {SOURCE_COLUMN!r}, got {row[:1]!r}")
                    locales = row[1:]
                    if not locales:
                        raise SystemExit(f"{path}:{line_no}: expected at least one locale column")
                    if any(not c or c != c.strip() for c in locales):
                        raise SystemExit(
                            f"{path}:{line_no}: invalid locale column name(s): {locales!r}")
                    if len(set(locales)) != len(locales):
                        raise SystemExit(f"{path}:{line_no}: duplicate locale column")
                    columns = [SOURCE_COLUMN, *locales]
                    continue
                if len(row) != len(columns):
                    raise SystemExit(
                        f"{path}:{line_no}: expected {len(columns)} columns, got {len(row)}")
                pattern = row[0]
                if not pattern:
                    raise SystemExit(f"{path}:{line_no}: empty pattern")
                if pattern in seen:
                    raise SystemExit(
                        f"{path}:{line_no}: duplicate pattern (first seen line {seen[pattern]}): {pattern!r}")
                seen[pattern] = line_no
                try:
                    compiled = re.compile(pattern)
                except re.error as exc:
                    raise SystemExit(f"{path}:{line_no}: invalid regex {pattern!r}: {exc}") from exc
                locales_map: dict[str, str] = {}
                for locale, cell in zip(columns[1:], row[1:]):
                    if cell == "":
                        continue
                    for ref in _GROUP_REF.findall(cell):
                        idx = int(ref)
                        if idx >= compiled.groups:
                            raise SystemExit(
                                f"{path}:{line_no}: locale {locale} references {{{idx}}} "
                                f"but pattern has {compiled.groups} capture group(s)")
                    locales_map[locale] = cell
                rows.append((pattern, locales_map))
    except csv.Error as exc:
        raise SystemExit(f"{path}: CSV parse error: {exc}") from exc
    if columns is None:
        raise SystemExit(f"{path}: missing header row")
    return rows


def check_table(path: Path = TABLE) -> int:
    rows = read_patterns(path)
    print(f"Pattern table OK: {len(rows)} patterns")
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("action", choices=["check"])
    parser.add_argument("--table", type=Path, default=TABLE,
                        help=f"pattern table path (default: {TABLE.relative_to(ROOT)})")
    args = parser.parse_args(argv)
    return check_table(args.table)


if __name__ == "__main__":
    raise SystemExit(main())
