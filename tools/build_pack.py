#!/usr/bin/env python3
"""Build the unified key-centric JSON language pack file.

A locale config lives in ``tools/packs/<locale>.py`` and defines metadata plus
optional pattern/ignore/script/row-type rules. Translations come from the locale
columns in ``tools/translations.csv``; edit that single table instead of
per-locale maps.

By default all configured locales are built into ``data/i18n/packs.json``:

    python tools/build_pack.py
    python tools/build_pack.py --check

The unified file has this shape::

    {
      "schema": 1,
      "locales": { "<locale>": { metadata, patterns, ignore, ... }, ... },
      "translations": { "<English key>": { "<locale>": "<translation>", ... }, ... }
    }

For compatibility, a single legacy per-locale JSON pack can be exported (for
example to create a user override pack)::

    python tools/build_pack.py --locale zh_CN --out /tmp/zh_CN.json

The table is RFC 4180 CSV (UTF-8) with header ``"English","<locale>",...``;
all fields are double-quoted and embedded quotes are written as ``""``. Cells
may contain real newlines, tabs and backslashes. Empty translation cells are
allowed (fall back to English). Malformed rows and duplicate English keys fail
the build.
"""

from __future__ import annotations

import argparse
import importlib.util
import json
import re
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
UNIFIED_PATH = ROOT / "data" / "i18n" / "packs.json"
PACKS_DIR = ROOT / "tools" / "packs"
if str(ROOT / "tools") not in sys.path:
    sys.path.insert(0, str(ROOT / "tools"))
import pattern_table  # noqa: E402
import translation_table  # noqa: E402


def _load_config(locale: str):
    path = PACKS_DIR / f"{locale}.py"
    if not path.is_file():
        raise SystemExit(
            f"Pack config not found: {path}\n"
            f"Create it from tools/packs/template.py and add a {locale!r} column to tools/translations.csv."
        )
    spec = importlib.util.spec_from_file_location(f"ghidra_i18n_pack_{locale}", path)
    if spec is None or spec.loader is None:
        raise SystemExit(f"Unable to load pack config: {path}")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    for attr in ("LOCALE", "NAME", "VERSION", "DESCRIPTION"):
        if not getattr(module, attr, None):
            raise SystemExit(f"{path} must define {attr}")
    return module


def _strip_mnemonic_amp(text: str) -> str:
    """Match ghidra.docking.action.MenuData.stripMnemonicAmp()."""
    if "&" not in text:
        return text
    out: list[str] = []
    previous_was_amp = False
    for ch in text:
        if ch != "&":
            out.append(ch)
            previous_was_amp = False
            continue
        if previous_was_amp:
            out.append("&")
        previous_was_amp = not previous_was_amp
    return "".join(out)


def load_translations(locale: str, table_path: Path | None = None) -> dict[str, str]:
    """Load one locale column from the unified translation table."""
    path = table_path or translation_table.TABLE
    if not path.is_file():
        raise SystemExit(f"Translation table not found: {path}")
    table = translation_table.read_table(path)
    if locale not in table:
        raise SystemExit(
            f"Locale {locale!r} is not a column in {path}. "
            f"Add a matching column to the unified translation table."
        )
    translations: dict[str, str] = {}
    conflicts: list[str] = []
    for raw_key, raw_value in table[locale].items():
        key = raw_key
        value = raw_value
        if not key or not value:
            continue
        if key in translations and translations[key] != value:
            conflicts.append(f"{key!r} -> {translations[key]!r} / {value!r}")
            continue
        translations[key] = value
    if conflicts:
        raise SystemExit("Conflicting translations:\n  " + "\n  ".join(conflicts))
    # Ghidra strips mnemonic '&' markers before rendering menu item text; expose
    # the stripped keys too so runtime lookups hit the same translation.
    html_entity = re.compile(r"&(?:[A-Za-z][A-Za-z0-9]*|#\d+|#x[0-9A-Fa-f]+);")
    for key, value in list(translations.items()):
        if "&" not in key or html_entity.search(key):
            continue
        stripped = _strip_mnemonic_amp(key)
        if stripped and stripped != key and stripped not in translations:
            translations[stripped] = value
    return translations


_GROUP_REF = re.compile(r"\{(\d+)\}")


def _normalize_patterns(raw_patterns) -> list[dict[str, str]]:
    normalized: list[dict[str, str]] = []
    errors: list[str] = []
    for i, item in enumerate(raw_patterns or []):
        if isinstance(item, dict):
            rx = item.get("regex")
            rep = item.get("replacement")
        else:
            try:
                rx, rep = item
            except Exception:
                errors.append(f"pattern {i}: expected (regex, replacement) or dict")
                continue
        if not isinstance(rx, str) or not rx:
            errors.append(f"pattern {i}: empty regex")
            continue
        if not isinstance(rep, str) or not rep:
            errors.append(f"pattern {i}: empty replacement")
            continue
        try:
            compiled = re.compile(rx)
        except re.error as exc:
            errors.append(f"pattern {i}: invalid regex {rx!r}: {exc}")
            continue
        groups = compiled.groups
        for ref in _GROUP_REF.findall(rep):
            idx = int(ref)
            # {0} maps to regex group 1; {n} maps to group n+1.
            if idx >= groups:
                errors.append(
                    f"pattern {i}: replacement references {{{idx}}} but regex has "
                    f"{groups} capture group(s): {rx!r}")
                break
        normalized.append({"regex": rx, "replacement": rep})
    if errors:
        raise SystemExit("Invalid patterns:\n  " + "\n  ".join(errors))
    return normalized


def _validate_ignore_patterns(raw: list[str]) -> list[str]:
    result: list[str] = []
    for i, rx in enumerate(raw or []):
        if not isinstance(rx, str) or not rx:
            raise SystemExit(f"Invalid ignorePatterns[{i}]: expected non-empty string")
        try:
            re.compile(rx)
        except re.error as exc:
            raise SystemExit(f"Invalid ignorePatterns[{i}] {rx!r}: {exc}") from exc
        result.append(rx)
    return result


def _configured_locales() -> list[str]:
    locales = sorted(
        p.stem for p in PACKS_DIR.glob("*.py")
        if p.stem not in {"template", "__init__"}
    )
    if not locales:
        raise SystemExit("No language packs found in tools/packs")
    return locales


def _load_shared_patterns() -> dict[str, list[tuple[str, str]]]:
    """Return {locale: [(regex, replacement), ...]} from pattern_templates.csv."""
    if not pattern_table.TABLE.is_file():
        return {}
    by_locale: dict[str, list[tuple[str, str]]] = {}
    for regex, replacements in pattern_table.read_patterns():
        for locale, replacement in replacements.items():
            by_locale.setdefault(locale, []).append((regex, replacement))
    return by_locale


def _locale_metadata(locale: str, cfg, shared_patterns: dict[str, list[tuple[str, str]]] | None = None) -> dict:
    if cfg.LOCALE != locale:
        raise SystemExit(
            f"{PACKS_DIR / (locale + '.py')} LOCALE={cfg.LOCALE!r}, expected {locale!r}")
    meta: dict = {
        "locale": cfg.LOCALE,
        "name": cfg.NAME,
        "version": cfg.VERSION,
        "description": cfg.DESCRIPTION,
    }
    script = getattr(cfg, "SCRIPT", None)
    if script:
        meta["script"] = script
    row_type_format = getattr(cfg, "ROW_TYPE_FORMAT", None)
    if row_type_format:
        meta["rowTypeFormat"] = row_type_format
    row_type_only_format = getattr(cfg, "ROW_TYPE_ONLY_FORMAT", None)
    if row_type_only_format:
        meta["rowTypeOnlyFormat"] = row_type_only_format
    meta["contexts"] = {}
    raw_patterns = list(getattr(cfg, "PATTERNS", []))
    if shared_patterns:
        raw_patterns.extend(shared_patterns.get(locale, []))
    meta["patterns"] = _normalize_patterns(raw_patterns)
    meta["ignore"] = [s for s in getattr(cfg, "IGNORE", []) if isinstance(s, str) and s]
    meta["ignorePatterns"] = _validate_ignore_patterns(getattr(cfg, "IGNORE_PATTERNS", []))
    return meta


def build_single_pack(locale: str, table_path: Path | None = None,
                      out_path: Path | None = None, check: bool = False) -> dict:
    """Build a legacy single-locale JSON pack (useful for user override packs)."""
    cfg = _load_config(locale)
    meta = _locale_metadata(locale, cfg, _load_shared_patterns())
    if out_path is None:
        out_path = ROOT / "data" / "i18n" / f"{locale}.json"
    translations = load_translations(locale, table_path)
    out: dict = {}
    for key in ("locale", "name", "version", "description", "script",
                "rowTypeFormat", "rowTypeOnlyFormat"):
        if key in meta:
            out[key] = meta[key]
    out["translations"] = dict(
        sorted(translations.items(), key=lambda kv: (kv[0].lower(), kv[0])))
    out["contexts"] = meta["contexts"]
    out["patterns"] = meta["patterns"]
    out["ignore"] = meta["ignore"]
    out["ignorePatterns"] = meta["ignorePatterns"]

    text = json.dumps(out, ensure_ascii=False, indent=2) + "\n"
    if check:
        if not out_path.is_file():
            raise SystemExit(f"Missing generated pack: {out_path}")
        existing = out_path.read_text(encoding="utf-8")
        if existing != text:
            raise SystemExit(
                f"{out_path} is out of date. Run: python tools/build_pack.py --locale {locale} --out {out_path}")
        return out
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(text, encoding="utf-8")
    print(f"Wrote {len(translations)} translations, {len(meta['patterns'])} patterns to {out_path}")
    return out


def build_unified(table_path: Path | None = None, out_path: Path | None = None,
                  check: bool = False, locales: list[str] | None = None) -> dict:
    """Build the single key-centric packs.json for all configured locales."""
    if out_path is None:
        out_path = UNIFIED_PATH
    targets = sorted(locales) if locales else _configured_locales()
    shared_patterns = _load_shared_patterns()
    locale_meta: dict[str, dict] = {}
    by_key: dict[str, dict[str, str]] = {}
    total_patterns = 0
    for locale in targets:
        cfg = _load_config(locale)
        meta = _locale_metadata(locale, cfg, shared_patterns)
        locale_meta[locale] = meta
        total_patterns += len(meta["patterns"])
        translations = load_translations(locale, table_path)
        for key, value in translations.items():
            by_key.setdefault(key, {})[locale] = value
    translations_out: dict[str, dict[str, str]] = {}
    for key in sorted(by_key, key=lambda k: (k.lower(), k)):
        values = by_key[key]
        translations_out[key] = {loc: values[loc] for loc in sorted(values)}
    out = {
        "schema": 1,
        "locales": {loc: locale_meta[loc] for loc in sorted(locale_meta)},
        "translations": translations_out,
    }
    text = json.dumps(out, ensure_ascii=False, indent=2) + "\n"
    if check:
        if not out_path.is_file():
            raise SystemExit(f"Missing generated packs file: {out_path}")
        existing = out_path.read_text(encoding="utf-8")
        if existing != text:
            raise SystemExit(
                f"{out_path} is out of date. Run: python tools/build_pack.py")
        return out
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text(text, encoding="utf-8")
    print(
        f"Wrote {len(translations_out)} translations, {total_patterns} patterns "
        f"across {len(locale_meta)} locales to {out_path}"
    )
    return out


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--locale", default="all",
                        help="Locale code for a legacy single-pack export, or 'all' "
                             "(default: build unified packs.json)")
    parser.add_argument("--table", type=Path, default=None,
                        help="Unified translation table CSV (default: tools/translations.csv)")
    parser.add_argument("--out", type=Path, default=None,
                        help="Output path (default: data/i18n/packs.json for all, "
                             "data/i18n/<locale>.json for a single locale)")
    parser.add_argument("--check", action="store_true",
                        help="Verify output is up to date without writing")
    args = parser.parse_args(argv)
    if args.locale == "all":
        build_unified(table_path=args.table, out_path=args.out, check=args.check)
        if args.check:
            print(f"{(args.out or UNIFIED_PATH)} is up to date.")
        return 0
    if args.out is None:
        parser.error("--out is required for a single-locale legacy export; "
                     "use --locale all (default) to build unified packs.json")
    build_single_pack(args.locale, args.table, args.out, check=args.check)
    if args.check:
        print(f"{args.out} is up to date.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
