# Ghidra I18n

Runtime localization extension for Ghidra. Translates Ghidra's Swing UI using bundled JSON language packs without modifying Ghidra.

## Languages

Bundled: `zh_CN` (简体中文), `zh_TW` (繁體中文), `ja` (日本語), `ru` (Русский), `de` (Deutsch), `es` (Español), `pt` (Português).

`en` restores the original English UI.

## Features

- Runtime translation for menus, actions, dialogs, labels, tabs, borders, tooltips, table headers, trees/lists/tables, and HTML text.
- Live locale switching under **Tools -> Ghidra I18n -> Language Settings...** (`en` and bundled languages).
- Untranslated string export and user override packs.
- Dynamic pattern rules and target-script guard to avoid retranslating translated text.

## Requirements

- Ghidra 12.2
- JDK/Gradle supported by Ghidra
- Python 3.9+ for optional pack/coverage tools

## Install

1. Build the extension or obtain the release zip from `dist/`.
2. In Ghidra: **File -> Install Extensions...**, select `dist/ghidra_<version>_GhidraI18n.zip`, and restart.
3. Enable the extension for the tool (default in CodeBrowser/Front End).
4. Choose a locale under **Tools -> Ghidra I18n -> Language Settings...**.

## Build

Set `GHIDRA_INSTALL_DIR` to your Ghidra directory, then run:

```bash
gradle --console=plain distributeExtension
```

The zip is written to `dist/`.

## Usage

Actions under **Tools -> Ghidra I18n**:

- **Language Settings...** — enable translation, choose locale, configure tooltips/borders/missing-string collection.
- **Reload Language Pack** — reload after editing packs.
- **Export Untranslated Strings...** — export TSV of untranslated UI strings.
- **Translation Statistics...** — show pack and runtime statistics.

Runtime files live in `<Ghidra user dir>/i18n/`:

- `config.properties`
- `packs/<locale>.json` (user override packs)
- `missing/missing_<locale>.tsv`

## Translation data

All bundled translations live in `tools/translations.csv` (single canonical RFC 4180 CSV table, one row per English key, one column per locale). Shared dynamic message/header patterns live in `tools/pattern_templates.csv` (one regex per row, one replacement column per locale). Per-locale metadata and base patterns live in `tools/packs/<locale>.py`. The generated pack is `data/i18n/packs.json`.

```bash
python tools/translation_table.py check   # validate translation table
python tools/pattern_table.py check       # validate pattern table
python tools/build_pack.py                # rebuild data/i18n/packs.json
python tools/build_pack.py --check        # consistency check
```

User override packs use the legacy single-locale JSON format; export one with:

```bash
python tools/build_pack.py --locale zh_CN --out /tmp/zh_CN.json
```

Helper tools:

- `tools/extract_ui_strings.py` — extract candidate static UI strings from Ghidra source.
- `tools/extract_dynamic_templates.py` — extract dynamic string-concatenation templates from Ghidra UI calls.
- `tools/coverage.py` — report translation coverage.

See `CONTRIBUTING.md` and `tools/packs/README.md` for adding translations or languages.

## License

MIT. See `LICENSE`.
