# Contributing

Thanks for considering a contribution. This project is a Ghidra extension that
translates the Swing UI at runtime via JSON language packs.

## Ways to contribute

- Improve an existing language pack (add translations, patterns, or ignore rules).
- Add a new language pack under `tools/packs/` and a locale column in both `tools/translations.csv` and `tools/pattern_templates.csv`.
- Fix runtime translation coverage bugs (Swing components, tooltips, dynamic HTML,
  custom-painted UI) while avoiding translation of code/data values.
- Improve tooling: `tools/extract_ui_strings.py`, `tools/coverage.py`, pack builder.
- Report missing/untranslated strings with clear context and, if possible, the
  exported TSV entry (source, count, contexts).

## Development setup

1. Install Ghidra 12.2 and a JDK/Gradle supported by that Ghidra release.
2. Clone this repository.
3. Set `GHIDRA_INSTALL_DIR` to your Ghidra installation.
4. Build:

```bash
gradle --console=plain distributeExtension
```

5. Install `dist/ghidra_12.2_PUBLIC_*_GhidraI18n.zip` via Ghidra's
   **File -> Install Extensions...** and restart Ghidra.

## Language pack workflow

Do not edit `data/i18n/packs.json` by hand; edit the unified translation table
and/or the locale config, then regenerate the JSON pack.

The single canonical translation source is `tools/translations.csv`:

- One row per English key; columns `English`, `zh_CN`, `zh_TW`, `ja`, `ru`,
  `de`, `es`, `pt` (add new locale columns as needed).
- Standard RFC 4180 CSV (UTF-8), all fields double-quoted (`"..."`); embedded
  double quotes are written as `""`.
- Edit it directly in a spreadsheet or text editor. Cells may contain real
  newlines, tabs and backslashes — do not use `\n`/`\t` escape syntax. Empty
  cells mean no entry for that locale (runtime falls back to English).
- `tools/packs/<locale>.py` holds per-locale metadata, base patterns, ignore rules,
  script hints and row-type templates.
- `zh_TW` is a normal column in the table and can be edited directly.
- `tools/pattern_templates.csv` is the shared dynamic pattern table: one English
  regex (with capture groups) per row and one replacement column per locale
  (`{0}` = first capture group). Empty cells skip that pattern for the locale.

Validate the tables and rebuild/check the unified pack:

```bash
python tools/translation_table.py check   # validate translation table
python tools/pattern_table.py check       # validate pattern table
python tools/build_pack.py                 # rebuild data/i18n/packs.json
python tools/build_pack.py --check         # consistency check
```

To export a legacy single-locale JSON pack (for a user override pack):

```bash
python tools/build_pack.py --locale <locale> --out /path/to/<locale>.json
```

For a new language:

1. Copy `tools/packs/template.py` to `tools/packs/<locale>.py` and fill in
   `LOCALE`, `NAME`, `VERSION`, `DESCRIPTION`, and optionally `SCRIPT`,
   `ROW_TYPE_FORMAT`, `ROW_TYPE_ONLY_FORMAT`, `PATTERNS`, `IGNORE`,
   `IGNORE_PATTERNS`.
2. Add a matching `<locale>` column to `tools/translations.csv` and
   `tools/pattern_templates.csv` and fill in the translations.
3. Build and verify:

```bash
python tools/translation_table.py check
python tools/pattern_table.py check
python tools/build_pack.py
python tools/build_pack.py --check
```

No script changes are needed for a new language; `build_pack.py` automatically
discovers every `tools/packs/<locale>.py` config.

4. Test the pack in Ghidra: **Tools -> Ghidra I18n -> Language Settings...**
   select the locale; use **Reload Language Pack** after rebuilding the installed
   JSON; use **Export Untranslated Strings...** to find remaining strings.

### Pack quality rules

- Keep placeholders/format tokens intact (`%s`, `%d`, `{0}`, `{1}`, HTML tags).
- Do not translate identifiers, paths, hex values, class names, or code/data UI
  content; add such strings to `IGNORE`/`IGNORE_PATTERNS` if they are noisy.
- Prefer patterns for parameterized messages; validate capture-group references
  (`{0}` = first capture group). The builder rejects invalid patterns.
- Keep terminology consistent (e.g. dialog/action/verb forms) and avoid adding
  duplicate keys with different values.
- When changing `script` or row-type templates, update tests/coverage and verify
  live switching between `en` and the target locale.

## Coverage and missing-string export

- `tools/extract_ui_strings.py` scans Java sources/source zips for candidate
  static UI strings into a TSV.
- `tools/extract_dynamic_templates.py` scans Java UI calls/constructors for
  concatenated string templates and emits regex-ready template TSV rows.
- `tools/coverage.py` reports coverage against a built pack:

```bash
python tools/extract_ui_strings.py /path/to/extracted/ghidra-src -o build/full_strings.tsv
python tools/coverage.py --strings build/full_strings.tsv --locale zh_CN
```

Point the extractor at extracted Java source trees (or unpacked source zip
contents). The coverage script accepts `--out` to write a TSV report and
`--show N` to control how many uncovered strings are printed.

- In Ghidra, **Export Untranslated Strings...** writes
  `count<TAB>source<TAB>contexts` rows (with `\n`/`\t` escaped) for strings seen
  at runtime, including dynamic table-header tooltips.

## Pull request checklist

- [ ] Translation/config changes are made in `tools/translations.csv`,
      `tools/pattern_templates.csv` and/or `tools/packs/*.py`, and
      `data/i18n/packs.json` is regenerated with `tools/build_pack.py`.
- [ ] `python tools/build_pack.py --check`,
      `python tools/translation_table.py check` and
      `python tools/pattern_table.py check` pass.
- [ ] `gradle --console=plain distributeExtension` succeeds with
      `GHIDRA_INSTALL_DIR` set.
- [ ] Manually verified in Ghidra (at least CodeBrowser, Front End, Debugger or
      affected component) and tested switching `en` <-> target locale.
- [ ] No generated build artifacts, local user paths, or personal test files are
      committed.
- [ ] Commit message describes scope (runtime fix vs. pack update vs. tooling).

## Commit / PR scope

Keep runtime code changes separate from large translation-map updates when
reasonable. If a translation depends on new runtime behavior (HTML handling,
context rules, dynamic tooltips), include a short explanation in the PR body.

## Licensing

This project is licensed under the MIT License (see `LICENSE`). By contributing,
you agree that your contribution is distributed under the same license.
