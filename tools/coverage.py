#!/usr/bin/env python3
"""Coverage helper for GhidraI18n language packs.

Reports which extracted UI strings are not covered by the current language pack,
using the same lookup semantics as the Java runtime (exact, ellipsis fallback,
patterns, ignore rules, and target-script check).

Usage:
    python tools/coverage.py [--strings FILE] [--pack FILE] [--locale LOCALE]
                             [--out FILE] [--show N]

By default reads the unified ``data/i18n/packs.json`` and checks locale ``zh_CN``.
A legacy single-locale pack file is also accepted via ``--pack`` (its own locale
is used). If --strings is omitted, I18N_STRINGS is used, then
tools/core_strings.tsv or tools/full_strings.tsv when present.
"""
import argparse
import json
import os
import re
import sys

CODE_START_RE = re.compile(
    r'^(if|for|while|return|public|private|protected|import|package|else|catch|'
    r'try|throw|new|final|static|void|int|long|boolean|String|char|byte|short|'
    r'float|double|class|interface|enum|switch|case|break|continue|do|this|super)\b')
CLASS_NAME_RE = re.compile(
    r'^[A-Z][A-Za-z0-9]+(Command|Dialog|Panel|Plugin|Provider|Action|Manager|Model|'
    r'Table|Tree|View|Editor|Factory|Exception|Error|Service|Listener|Handler)$')

KNOWN_SCRIPTS = {
    'han', 'kana', 'hangul', 'cyrillic', 'arabic', 'hebrew', 'devanagari', 'thai',
    'greek',
}

SCRIPT_RANGES = {
    'han': [(0x3400, 0x4DBF), (0x4E00, 0x9FFF), (0xF900, 0xFAFF)],
    'kana': [(0x3040, 0x309F), (0x30A0, 0x30FF), (0x31F0, 0x31FF), (0xFF66, 0xFF9D)],
    'hangul': [(0x1100, 0x11FF), (0x3130, 0x318F), (0xA960, 0xA97F),
               (0xAC00, 0xD7AF), (0xD7B0, 0xD7FF)],
    'cyrillic': [(0x0400, 0x052F), (0x2DE0, 0x2DFF), (0xA640, 0xA69F),
                 (0x1C80, 0x1C8F)],
    'arabic': [(0x0600, 0x06FF), (0x0750, 0x077F), (0x08A0, 0x08FF),
               (0xFB50, 0xFDFF), (0xFE70, 0xFEFF), (0x1EE00, 0x1EEFF)],
    'hebrew': [(0x0590, 0x05FF)],
    'devanagari': [(0x0900, 0x097F), (0xA8E0, 0xA8FF)],
    'thai': [(0x0E00, 0x0E7F)],
    'greek': [(0x0370, 0x03FF), (0x1F00, 0x1FFF)],
}

# Locale language prefix -> default target scripts (mirrors LanguagePack.java).
LOCALE_SCRIPTS = {
    'zh': ['han'], 'ja': ['kana', 'han'], 'ko': ['hangul'],
    'ru': ['cyrillic'], 'uk': ['cyrillic'], 'bg': ['cyrillic'], 'sr': ['cyrillic'],
    'mk': ['cyrillic'], 'be': ['cyrillic'], 'ab': ['cyrillic'], 'ba': ['cyrillic'],
    'tt': ['cyrillic'], 'kk': ['cyrillic'],
    'ar': ['arabic'], 'fa': ['arabic'], 'ur': ['arabic'], 'ps': ['arabic'],
    'he': ['hebrew'], 'iw': ['hebrew'],
    'hi': ['devanagari'], 'mr': ['devanagari'], 'ne': ['devanagari'],
    'sa': ['devanagari'],
    'th': ['thai'], 'el': ['greek'],
}


def looks_like_code(s: str) -> bool:
    st = s.strip()
    if not st:
        return True
    if st.startswith('//') or st.startswith('*') or st.startswith('/*'):
        return True
    if CODE_START_RE.match(st):
        return True
    if st.endswith(';') or st.endswith('{') or st.endswith('}') or st.endswith(','):
        return True
    if '//' in st or '->' in st or '===' in st or '!=' in st:
        return True
    if re.match(r'^[A-Za-z_][A-Za-z0-9_]*\.[A-Za-z_]', st):
        return True
    if CLASS_NAME_RE.match(st):
        return True
    if st.startswith('<html>') or st.startswith('<HTML>'):
        return False
    if st.startswith('<') and '>' in st and len(st) < 40 and ' ' not in st:
        return True
    if not re.search(r'[A-Za-z]', st):
        return True
    if re.fullmatch(r'[\w.\-/:\\]+', st) and not st[0].isupper():
        return True
    return False


def _in_ranges(cp: int, ranges) -> bool:
    for lo, hi in ranges:
        if lo <= cp <= hi:
            return True
    return False


def _script_tokens(script_hint: str | None, locale: str) -> list[str]:
    if script_hint:
        return [tok.lower() for tok in script_hint.replace(',', ' ').split() if tok]
    lang = (locale or '').replace('-', '_').split('_')[0].lower()
    return LOCALE_SCRIPTS.get(lang, [])


def contains_target_script(text: str, locale: str, script_hint: str | None) -> bool:
    tokens = _script_tokens(script_hint, locale)
    if not tokens:
        return False
    active = [tok for tok in tokens if tok in KNOWN_SCRIPTS]
    if not active:
        return False
    for ch in text:
        cp = ord(ch)
        for tok in active:
            if _in_ranges(cp, SCRIPT_RANGES[tok]):
                return True
    return False


class Pack:
    def __init__(self, path: str, locale: str | None = None):
        with open(path, encoding='utf-8') as f:
            data = json.load(f)
        if 'locales' in data and 'translations' in data:
            # Unified key-centric packs.json: {"locales": {loc: meta},
            # "translations": {key: {loc: value}}}
            locales = data.get('locales', {})
            code = locale or 'zh_CN'
            if code not in locales:
                raise SystemExit(f"locale {code!r} not found in {path}")
            meta = dict(locales[code])
            translations = {}
            for key, by_locale in data.get('translations', {}).items():
                if isinstance(by_locale, dict) and code in by_locale:
                    translations[key] = by_locale[code]
            data = dict(meta)
            data.setdefault('locale', code)
            data['translations'] = translations
        self.translations = data.get('translations', {})
        self.patterns = [(re.compile(p['regex']), p['replacement'])
                         for p in data.get('patterns', [])]
        self.ignore = set(data.get('ignore', []))
        self.ignore_patterns = [re.compile(p) for p in data.get('ignorePatterns', [])]
        self.version = data.get('version', '?')
        self.locale = data.get('locale', locale or '?')
        self.script = data.get('script')

    def lookup(self, s: str):
        if not s:
            return None
        if s in self.ignore or any(p.match(s) for p in self.ignore_patterns):
            return None
        if contains_target_script(s, self.locale, self.script):
            return None
        if s in self.translations:
            return self.translations[s]
        for suffix in ('...', '\u2026'):
            if s.endswith(suffix):
                base = self.lookup(s[:-len(suffix)])
                if base:
                    return base + suffix
        for rx, rep in self.patterns:
            m = rx.fullmatch(s)
            if m:
                def repl(g):
                    idx = int(g.group(1))
                    return m.group(idx + 1) if idx < len(m.groups()) else ''
                return re.sub(r'\{(\d+)\}', repl, rep)
        return None


def unescape_field(s: str) -> str:
    out = []
    i = 0
    while i < len(s):
        ch = s[i]
        if ch != '\\':
            out.append(ch)
            i += 1
            continue
        i += 1
        if i >= len(s):
            out.append('\\')
            break
        code = s[i]
        i += 1
        if code == 'n':
            out.append('\n')
        elif code == 'r':
            out.append('\r')
        elif code == 't':
            out.append('\t')
        elif code == '\\':
            out.append('\\')
        else:
            out.append(code)
    return ''.join(out)


def escape_field(s: str) -> str:
    return (s.replace('\\', '\\\\').replace('\t', '\\t')
             .replace('\r', '\\r').replace('\n', '\\n'))


def load_strings(path: str):
    """Load the strict single-line TSV produced by extract_ui_strings.py."""
    rows = []
    with open(path, encoding='utf-8', errors='replace') as f:
        for raw in f:
            line = raw.rstrip('\r\n')
            if not line or line.startswith('#'):
                continue
            parts = line.split('\t')
            if len(parts) < 3:
                continue
            if parts[0] == 'source' and parts[1] == 'count':
                continue
            src = unescape_field(parts[0])
            try:
                cnt = int(parts[1])
            except ValueError:
                cnt = 1
            ex = unescape_field('\t'.join(parts[2:]))
            rows.append((cnt, src, ex))
    return rows


def main():
    ap = argparse.ArgumentParser()
    here = os.path.dirname(os.path.abspath(__file__))
    root = os.path.dirname(here)
    default_strings = os.environ.get('I18N_STRINGS')
    if not default_strings:
        candidates = [
            os.path.join(root, 'tools', 'core_strings.tsv'),
            os.path.join(root, 'tools', 'full_strings.tsv'),
        ]
        default_strings = next((p for p in candidates if os.path.exists(p)),
                               candidates[0])
    ap.add_argument('--strings', default=default_strings)
    ap.add_argument('--pack', default=os.path.join(root, 'data', 'i18n', 'packs.json'))
    ap.add_argument('--locale', default='zh_CN', help='Locale inside unified packs.json (default: zh_CN)')
    ap.add_argument('--out', default='')
    ap.add_argument('--show', type=int, default=60)
    ap.add_argument('--all', action='store_true',
                    help='include strings that look like code fragments')
    args = ap.parse_args()
    if not os.path.exists(args.strings):
        ap.error(f'strings file not found: {args.strings} '
                 f'(set I18N_STRINGS or create tools/core_strings.tsv/full_strings.tsv)')
    if not os.path.exists(args.pack):
        ap.error(f'language pack not found: {args.pack}')

    pack = Pack(args.pack, args.locale)
    rows = load_strings(args.strings)
    total = len(rows)
    covered = 0
    weighted_total = 0
    weighted_covered = 0
    uncovered = []
    for cnt, src, ex in rows:
        weighted_total += cnt
        hit = pack.lookup(src) is not None
        if hit:
            covered += 1
            weighted_covered += cnt
        else:
            if args.all or not looks_like_code(src):
                uncovered.append((cnt, src, ex))

    uncovered.sort(key=lambda r: (-r[0], r[1]))
    print(f"pack {pack.locale} v{pack.version}: {len(pack.translations)} translations, "
          f"{len(pack.patterns)} patterns")
    print(f"strings: {total}, covered: {covered} ({covered / max(total, 1) * 100:.1f}%), "
          f"weighted: {weighted_covered}/{weighted_total} "
          f"({weighted_covered / max(weighted_total, 1) * 100:.1f}%)")
    print(f"uncovered plausible: {len(uncovered)}")
    if args.out:
        with open(args.out, 'w', encoding='utf-8', newline='\n') as f:
            for cnt, src, ex in uncovered:
                f.write(f"{cnt}\t{escape_field(src)}\t{escape_field(ex)}\n")
        print(f"wrote {args.out}")
    for cnt, src, ex in uncovered[:args.show]:
        print(f"{cnt:>3}  {src}")


if __name__ == '__main__':
    main()
