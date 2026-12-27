# Language pack configs

Each `<locale>.py` file in this directory supplies metadata for one bundled
language pack:

- `LOCALE`, `NAME`, `VERSION`, `DESCRIPTION` (required)
- `PATTERNS`: list of locale-specific `(regex, replacement)` tuples (`{0}` = first capture group). Shared patterns for all locales live in `tools/pattern_templates.csv` and are merged automatically.
- `IGNORE`, `IGNORE_PATTERNS`: exact strings and regexes that must not be translated
- `SCRIPT` (optional): target-script hint such as `han`, `kana han`, `cyrillic`
- `ROW_TYPE_FORMAT` / `ROW_TYPE_ONLY_FORMAT` (optional): templates for Ghidra's
  dynamic "(for row type: X)" headers

Translations live in the canonical table `tools/translations.csv` (one row per
English key, one column per locale). Build the unified pack with:

```bash
python tools/build_pack.py
```

Bundled configurations: `zh_CN.py`, `zh_TW.py`, `ja.py`, `ru.py`, `de.py`, `es.py`, `pt.py`.
See `template.py` for a starting point for new languages.

## Unified multi-language generation

`tools/build_pack.py` validates the unified table and rebuilds the single
bundled `data/i18n/packs.json` file:

```bash
python tools/build_pack.py
python tools/build_pack.py --check
```

To export a legacy single-locale JSON pack (e.g. for a user override pack):

```bash
python tools/build_pack.py --locale zh_TW --out /tmp/zh_TW.json
```

## Unified translation table

`tools/translations.csv` is the **single canonical translation source** with one
row per English key and columns for `English`, `zh_CN`, `zh_TW`, `ja`, `ru`,
`de`, `es`, `pt`. Edit it directly in a spreadsheet or editor, then rebuild the
unified pack:

```bash
python tools/translation_table.py check  # validate table structure
python tools/build_pack.py                # rebuild data/i18n/packs.json
```

The table is standard RFC 4180 CSV (UTF-8): every field is double-quoted
(`"..."`), embedded quotes are written as `""`, and cells may contain real
newlines, tabs and backslashes (no `\n`/`\t` escape syntax). Empty cells are
allowed and mean that locale has no entry (falls back to English). To add a new
language, add a locale column to the table and a matching config in
`tools/packs/<locale>.py`.

## Unified dynamic pattern table

`tools/pattern_templates.csv` stores shared regex/replacement patterns for
dynamic strings (e.g. `"Skipping over " + name + " ..."`). The first column is
the English regular expression; each locale column holds the replacement text
where `{0}` is capture group 1, `{1}` is group 2, etc. Empty cells skip that
pattern for the locale. Validate and rebuild with:

```bash
python tools/pattern_table.py check
python tools/build_pack.py
```
