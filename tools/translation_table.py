#!/usr/bin/env python3
"""Read and validate the unified multi-language translation table.

The single canonical translation source is ``tools/translations.csv``, a
spreadsheet-friendly CSV (RFC 4180, UTF-8) with one row per English key and one
column per locale:

    "English","zh_CN","zh_TW","ja","ru","de","es","pt"

Every field is double-quoted; embedded quotes are written as ``""``. Cells may
contain real newlines, tabs and backslashes (no ``\\n``/``\\t`` escape syntax).
Edit the table directly (or with a spreadsheet), then rebuild the unified JSON pack:

    python tools/build_pack.py

Empty cells mean that locale has no entry for that key (runtime falls back to
the English original). Add a new language by adding a new locale column and a
matching ``tools/packs/<locale>.py`` config module.
"""
from __future__ import annotations

import argparse
import csv
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
TABLE = ROOT / "tools" / "translations.csv"
SOURCE_COLUMN = "English"


def read_table(path: Path = TABLE) -> dict[str, dict[str, str]]:
    """Return {locale: {English: translation}} for non-empty cells."""
    if not path.is_file():
        raise SystemExit(f"translation table not found: {path}")
    columns: list[str] | None = None
    keys: set[str] = set()
    result: dict[str, dict[str, str]] = {}
    try:
        with path.open("r", encoding="utf-8-sig", newline="") as f:
            reader = csv.reader(f, strict=True)
            for row in reader:
                line_no = reader.line_num
                if not row or all(cell == "" for cell in row):
                    continue
                if columns is None:
                    if not row or row[0] != SOURCE_COLUMN:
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
                    result = {loc: {} for loc in locales}
                    continue
                if len(row) != len(columns):
                    raise SystemExit(
                        f"{path}:{line_no}: expected {len(columns)} columns, got {len(row)}")
                key = row[0]
                if not key or not key.strip():
                    raise SystemExit(f"{path}:{line_no}: empty English key")
                if key in keys:
                    raise SystemExit(f"{path}:{line_no}: duplicate English key {key!r}")
                keys.add(key)
                for loc, cell in zip(columns[1:], row[1:]):
                    if cell != "":
                        result[loc][key] = cell
    except csv.Error as exc:
        raise SystemExit(f"{path}: CSV parse error: {exc}") from exc
    if columns is None:
        raise SystemExit(f"{path}: missing header row")
    return result


def check_table(table_path: Path = TABLE) -> int:
    table = read_table(table_path)
    keys = set()
    for entries in table.values():
        keys.update(entries)
    print(
        f"Translation table OK: {len(keys)} keys, {len(table)} locales "
        f"({', '.join(table)})"
    )
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("action", choices=["check"])
    parser.add_argument("--table", type=Path, default=TABLE,
                        help=f"translation table path (default: {TABLE.relative_to(ROOT)})")
    args = parser.parse_args(argv)
    return check_table(args.table)


if __name__ == "__main__":
    raise SystemExit(main())
