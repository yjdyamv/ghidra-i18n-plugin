#!/usr/bin/env python3
"""Extract candidate UI strings from Ghidra source trees for language packs.

Usage:
    python tools/extract_ui_strings.py <source-dir> [<source-dir> ...] [-o strings.tsv]

The script heuristically scans Java sources (and optionally .properties files)
for string literals used in Swing components, dialog titles, menus, tooltips,
plugin metadata, etc.  It does not require the Ghidra tree to be built.

Output is a strict, single-line-per-record TSV.  Tabs, newlines and backslashes
inside extracted strings are escaped so that quotes in strings can never corrupt
the file (the previous extractor used csv quoting and was corrupted by UI
strings containing a literal double-quote character).
"""
from __future__ import annotations

import argparse
import collections
import os
import re
import sys

# Patterns capturing the *first* string argument of common UI calls.
PATTERNS = [
    # Swing / Ghidra component constructors (JLabel, GLabel, JButton, GMenuItem, ...)
    re.compile(r'new\s+[A-Za-z_][A-Za-z0-9_]*'
               r'(?:Label|Button|CheckBox|RadioButton|ToggleButton|MenuItem|'
               r'CheckBoxMenuItem|RadioButtonMenuItem|Menu|TextArea|TextPane|'
               r'EditorPane)\s*\(\s*"((?:[^"\\]|\\.)*)"'),
    # Dialog / window titles from constructors
    re.compile(r'super\s*\(\s*"((?:[^"\\]|\\.)*)"\s*[,)]'),
    # Text setters
    re.compile(r'\.set(?:Text|Title|ToolTipText|Description|Message)\s*\(\s*"((?:[^"\\]|\\.)*)"'),
    re.compile(r'\.set(?:Ok|Cancel|Apply|Default|Help)ButtonText\s*\(\s*"((?:[^"\\]|\\.)*)"'),
    # Tabs
    re.compile(r'\.(?:addTab|insertTab)\s*\(\s*"((?:[^"\\]|\\.)*)"'),
    # Menus / actions
    re.compile(r'new\s+MenuData\s*\(\s*new\s+String\s*\[\s*\]\s*\{([^}]*)\}'),
    re.compile(r'new\s+DockingAction\s*\(\s*"((?:[^"\\]|\\.)*)"'),
    # ActionBuilder("Name").menuPath(MENU, "Item...").description("...")
    re.compile(r'new\s+ActionBuilder\s*\(\s*"((?:[^"\\]|\\.)*)"'),
    re.compile(r'\.(?:menuPath|menuBarPath|popupMenuPath|toolBarPath)\s*\(([^;]*?)\)\s*(?:\.|;)'),
    re.compile(r'\.description\s*\(\s*"((?:[^"\\]|\\.)*)"\s*\)'),
    # Borders
    re.compile(r'createTitledBorder\s*\(\s*"((?:[^"\\]|\\.)*)"'),
    re.compile(r'new\s+TitledBorder\s*\(\s*"((?:[^"\\]|\\.)*)"'),
    # Plugin metadata
    re.compile(r'shortDescription\s*=\s*"((?:[^"\\]|\\.)*)"', re.S),
    re.compile(r'\bdescription\s*=\s*"((?:[^"\\]|\\.)*)"', re.S),
]

# Combo boxes / lists constructed with literal arrays: new JComboBox<>(new String[]{...})
COMBO_ARRAY = re.compile(
    r'new\s+(?:JComboBox|GComboBox)[^;{]*?new\s+String\s*\[\s*\]\s*\{([^}]*)\}',
    re.S)

# Message/dialog helper calls: collect string literals in the call arguments.
MESSAGE_CALL = re.compile(
    r'\b(?:Msg|OptionDialog|JOptionPane)\.show\w*\s*\((.*?)\)\s*(?:;|\+)',
    re.S)

STR_LIT = re.compile(r'"((?:[^"\\]|\\.)*)"')

# Adjacent string literals joined with '+' are one UI string at runtime (for
# example long messages split across source lines).  Merge them before the
# UI-call patterns run so coverage sees the same string the user sees.
_MERGE_LITERAL_RE = re.compile(r'"((?:[^"\\]|\\.)*)"\s*\+\s*"((?:[^"\\]|\\.)*)"')


def merge_string_literals(text: str) -> str:
    """Collapse adjacent literal concatenations such as ``"a" + "b"``."""
    for _ in range(10):
        merged = _MERGE_LITERAL_RE.sub(lambda m: '"' + m.group(1) + m.group(2) + '"', text)
        if merged == text:
            break
        text = merged
    return text


# Additional non-HTML UI patterns.  These cover strings that are not passed
# directly to a setter: table column names returned from methods, enum option
# labels, column/header arrays, and string constants referenced from UI calls.
UI_RETURN_RE = re.compile(
    r'\bString\s+get(?:ColumnName|ColumnDisplayName|DisplayName|HeaderText|'
    r'TabName|Title|Label|Text)\s*\([^)]*\)\s*\{([^{}]*)\}', re.S)
ENUM_CONST_RE = re.compile(
    r'^\s*[A-Z][A-Z0-9_]*\s*\(\s*"((?:[^"\\]|\\.)*)"', re.M)
STRING_ARRAY_RE = re.compile(
    r'(?:(?:String\s*\[\s*\]\s*\w+)|(?:new\s+String\s*\[\s*\]))'
    r'\s*(?:=\s*)?\{([^{}]*)\}', re.S)
STRING_ASSIGN_RE = re.compile(
    r'\b(?:(?:public|private|protected)\s+)?(?:static\s+)?(?:final\s+)?'
    r'String\s+(\w+)\s*=\s*"((?:[^"\\]|\\.)*)"')
UI_USAGE_RE = re.compile(
    r'(?:set(?:Text|Title|ToolTipText|Description|Message)|'
    r'new\s+[A-Za-z0-9_]*(?:Label|Button|CheckBox|RadioButton|ToggleButton|'
    r'MenuItem|CheckBoxMenuItem|RadioButtonMenuItem|Menu|Tab|Panel|Dialog)?\s*\(|'
    r'ActionBuilder|DockingAction|MenuData|createTitledBorder|new\s+TitledBorder|'
    r'addTab|insertTab|menuPath|menuBarPath|popupMenuPath|toolBarPath|'
    r'\.description\s*\(|Msg\.show\w*|OptionDialog\.show\w*|'
    r'JOptionPane\.show\w*|new\s+String\s*\[\s*\]\s*\{)')

_UI_CLASS_SUFFIXES = (
    'Panel', 'Dialog', 'Provider', 'Plugin', 'Action', 'Editor', 'Options',
    'Chooser', 'Wizard', 'Filter', 'TableModel', 'View', 'Manager', 'Display',
    'Task', 'Label', 'Button', 'Menu', 'Form', 'Page', 'Component', 'Window',
    'Frame', 'Field', 'Preference', 'Preferences',
)


def is_html_like(s: str) -> bool:
    return bool(re.search(r'</?[A-Za-z!/][^>]*>', s))


def is_plausible_new_ui_text(s: str) -> bool:
    """Conservative phrase filter for the extended patterns (avoids constants)."""
    if not (2 <= len(s) <= 250):
        return False
    if is_html_like(s):
        return False
    if not re.search(r'[A-Za-z]', s):
        return False
    has_space = any(ch.isspace() for ch in s)
    if any(ch.isdigit() for ch in s) and not has_space:
        return False
    if '_' in s and not has_space:
        return False
    if s.isupper() or s.islower():
        return False
    if has_space:
        return len(s) >= 4
    return s[0].isupper() and len(s) >= 3 and s[1:].islower()


def _is_ui_class(filename: str) -> bool:
    stem = filename.rsplit('.', 1)[0]
    return any(stem.endswith(suffix) for suffix in _UI_CLASS_SUFFIXES)


def _decode_java_escapes(s: str) -> str:
    """Decode Java string-literal escapes without mangling non-ASCII text."""
    out: list[str] = []
    i = 0
    n = len(s)
    simple = {
        'n': '\n', 'r': '\r', 't': '\t', 'b': '\b', 'f': '\f',
        '"': '"', "'": "'", '\\': '\\', 's': ' ',
    }
    while i < n:
        ch = s[i]
        if ch != '\\':
            out.append(ch)
            i += 1
            continue
        i += 1
        if i >= n:
            break
        c = s[i]
        i += 1
        if c == 'u':
            # Java allows multiple 'u' characters after the backslash.
            while i < n and s[i] == 'u':
                i += 1
            hex_digits = s[i:i + 4]
            if len(hex_digits) == 4 and all(h in '0123456789abcdefABCDEF' for h in hex_digits):
                out.append(chr(int(hex_digits, 16)))
                i += 4
            else:
                out.append('\\u')
        elif c in '01234567':
            digits = c
            while i < n and len(digits) < 3 and s[i] in '01234567':
                digits += s[i]
                i += 1
            try:
                out.append(chr(int(digits, 8)))
            except ValueError:
                out.append(digits)
        elif c in simple:
            out.append(simple[c])
        else:
            out.append(c)
    return ''.join(out)


def clean(s: str) -> str:
    return _decode_java_escapes(s).strip()


def strip_java_comments(text: str) -> str:
    """Remove Java comments while preserving string/char literals and text blocks."""
    out: list[str] = []
    i = 0
    n = len(text)
    state = 'code'
    while i < n:
        ch = text[i]
        nxt = text[i + 1] if i + 1 < n else ''
        if state == 'code':
            if ch == '/' and nxt == '/':
                state = 'line_comment'
                i += 2
                continue
            if ch == '/' and nxt == '*':
                state = 'block_comment'
                i += 2
                continue
            if ch == '"' and text.startswith('"""', i):
                out.append('"""')
                i += 3
                state = 'text_block'
                continue
            if ch == '"':
                out.append(ch)
                i += 1
                state = 'string'
                continue
            if ch == "'":
                out.append(ch)
                i += 1
                state = 'char'
                continue
            out.append(ch)
            i += 1
        elif state == 'line_comment':
            if ch == '\n':
                out.append('\n')
                state = 'code'
            i += 1
        elif state == 'block_comment':
            if ch == '*' and nxt == '/':
                state = 'code'
                i += 2
                continue
            if ch == '\n':
                out.append('\n')
            i += 1
        elif state in ('string', 'char'):
            out.append(ch)
            i += 1
            if ch == '\\' and i < n:
                out.append(text[i])
                i += 1
            elif (state == 'string' and ch == '"') or (state == 'char' and ch == "'"):
                state = 'code'
        elif state == 'text_block':
            if text.startswith('"""', i):
                out.append('"""')
                i += 3
                state = 'code'
                continue
            if ch == '\\' and nxt:
                out.append(ch)
                out.append(nxt)
                i += 2
                continue
            out.append(ch)
            i += 1
    return ''.join(out)


def extract_file(path: str):
    try:
        with open(path, "r", encoding="utf-8", errors="ignore") as f:
            text = f.read()
    except OSError:
        return
    text = strip_java_comments(text)
    text = merge_string_literals(text)
    yield from _extract_literals(text, _is_ui_class(os.path.basename(path)),
                                 path.replace('\\', '/'))


def _extract_literals(text: str, ui_class: bool = False, source_path: str = ''):
    for pat in PATTERNS:
        for m in pat.finditer(text):
            if pat.pattern.startswith(r'new\s+MenuData') or 'menuPath' in pat.pattern:
                # Collect the string literals inside the matched argument list.
                for sm in STR_LIT.finditer(m.group(1)):
                    val = clean(sm.group(1))
                    if val:
                        yield val
            else:
                val = clean(m.group(1))
                if val:
                    yield val
    for m in COMBO_ARRAY.finditer(text):
        for sm in STR_LIT.finditer(m.group(1)):
            val = clean(sm.group(1))
            if val:
                yield val
    for m in MESSAGE_CALL.finditer(text):
        for sm in STR_LIT.finditer(m.group(1)):
            val = clean(sm.group(1))
            if val:
                yield val

    # Extended non-HTML patterns (table column names, enum labels, UI constants).
    for m in UI_RETURN_RE.finditer(text):
        for sm in STR_LIT.finditer(m.group(1)):
            val = clean(sm.group(1))
            if val and is_plausible_new_ui_text(val):
                yield val

    # Enum constant string arguments are user-visible choice labels in many UI
    # enums.  Skip database/internal enum packages to avoid schema constants.
    lowered_path = source_path.lower()
    if ('/database/' not in lowered_path and '/db/' not in lowered_path and
            not lowered_path.endswith('adapter.java')):
        for m in ENUM_CONST_RE.finditer(text):
            val = clean(m.group(1))
            if val and is_plausible_new_ui_text(val):
                yield val

    if ui_class:
        for m in STRING_ARRAY_RE.finditer(text):
            values = [clean(sm.group(1)) for sm in STR_LIT.finditer(m.group(1))]
            values = [v for v in values if v and is_plausible_new_ui_text(v)]
            if 1 <= len(values) <= 30:
                yield from values

        assigns = []
        for m in STRING_ASSIGN_RE.finditer(text):
            val = clean(m.group(2))
            if val and is_plausible_new_ui_text(val):
                assigns.append((m.group(1), val, m.start(2)))
        if assigns:
            regions = []
            for m in UI_USAGE_RE.finditer(text):
                seg = text[m.start():m.start() + 400]
                semi = seg.find(';')
                if semi != -1:
                    seg = seg[:semi]
                regions.append(seg)
            ui_text = '\n'.join(regions)
            for var, val, pos in assigns:
                if re.search(r'\b' + re.escape(var) + r'\b', ui_text):
                    yield val


def _decode_properties_value(s: str) -> str:
    try:
        return _decode_java_escapes(s).strip()
    except Exception:
        return s.strip()


def extract_properties(path: str):
    """Extract visible values from Java .properties resource bundles."""
    try:
        with open(path, "r", encoding="utf-8", errors="ignore") as f:
            raw_lines = f.read().splitlines()
    except OSError:
        return
    # Join continuation lines (a line ending with an odd number of backslashes).
    lines: list[str] = []
    buf = ''
    for line in raw_lines:
        piece = line.lstrip() if buf else line
        if buf:
            buf += piece
        else:
            buf = piece
        trailing = len(buf) - len(buf.rstrip('\\'))
        if trailing % 2 == 1:
            buf = buf[:-1]
            continue
        lines.append(buf)
        buf = ''
    if buf:
        lines.append(buf)
    for line in lines:
        stripped = line.strip()
        if not stripped or stripped.startswith(('#', '!', '[')):
            continue
        # Find the first unescaped '=' or ':'
        sep_idx = -1
        escaped = False
        for i, ch in enumerate(stripped):
            if escaped:
                escaped = False
                continue
            if ch == '\\':
                escaped = True
                continue
            if ch in '=:':
                sep_idx = i
                break
            if ch.isspace():
                sep_idx = i
                break
        if sep_idx < 0:
            continue
        value = stripped[sep_idx + 1:].lstrip(' \t=:')
        if not value:
            continue
        val = _decode_properties_value(value)
        if not val or len(val) < 2:
            continue
        # Theme files are full of internal color keys / paths; only keep
        # phrase-like values from real resource bundles.
        if val.startswith('#') or re.fullmatch(r'[a-z0-9_.\-/\\:]+', val):
            continue
        if ' ' not in val and not val[0].isupper():
            continue
        yield val


def _is_test_or_build_path(path: str) -> bool:
    p = path.replace('\\', '/').lower()
    return ('/src/test' in p or '/test/' in p or '/build/' in p or
            '/builds/' in p or '/.gradle/' in p or '/node_modules/' in p or
            '/ghidra_scripts/' in p or '/developer_scripts/' in p)


def _escape_field(s: str) -> str:
    return (s.replace('\\', '\\\\').replace('\t', '\\t')
             .replace('\r', '\\r').replace('\n', '\\n'))


def main() -> int:
    ap = argparse.ArgumentParser()
    ap.add_argument("dirs", nargs="+")
    ap.add_argument("-o", "--output", default="strings.tsv")
    ap.add_argument("--min-len", type=int, default=1)
    ap.add_argument("--max-len", type=int, default=400)
    ap.add_argument("--include-properties", action="store_true",
                    help="also extract values from .properties resource bundles")
    ap.add_argument("--exclude-html", action="store_true",
                    help="omit strings containing HTML/XML markup")
    args = ap.parse_args()

    counts: collections.Counter[str] = collections.Counter()
    examples: dict[str, str] = {}
    for root in args.dirs:
        root_abs = os.path.abspath(root)
        for dirpath, dirnames, filenames in os.walk(root_abs):
            if _is_test_or_build_path(dirpath):
                dirnames[:] = []
                continue
            # Avoid walking test/build subtrees below this directory.
            dirnames[:] = [
                d for d in dirnames
                if d not in ('build', '.gradle', 'node_modules') and
                not _is_test_or_build_path(os.path.join(dirpath, d) + '/')
            ]
            for fn in filenames:
                is_java = fn.endswith(".java")
                is_props = args.include_properties and fn.endswith(".properties")
                if not (is_java or is_props):
                    continue
                p = os.path.join(dirpath, fn)
                rel = os.path.relpath(p, root_abs)
                values = extract_file(p) if is_java else extract_properties(p)
                for s in values:
                    if not (args.min_len <= len(s) <= args.max_len):
                        continue
                    if args.exclude_html and is_html_like(s):
                        continue
                    counts[s] += 1
                    examples.setdefault(s, rel)
    with open(args.output, "w", encoding="utf-8", newline="\n") as out:
        out.write("source\tcount\texample\n")
        for s, n in counts.most_common():
            out.write(f"{_escape_field(s)}\t{n}\t{_escape_field(examples[s])}\n")
    print(f"Wrote {len(counts)} unique strings to {args.output}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
