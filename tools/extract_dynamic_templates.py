#!/usr/bin/env python3
"""Extract dynamic UI string templates from Ghidra Java sources.

Unlike tools/extract_ui_strings.py (which collects static string literals), this
script finds UI calls/constructors whose text is built from literals plus
runtime values, e.g. ``"Skipping over " + name + " ..."``.  Results are emitted
as a TSV with the reconstructed template, an equivalent regular expression, and
an example source reference.

Usage:
    python tools/extract_dynamic_templates.py <source-dir> [...] -o templates.tsv
"""
from __future__ import annotations

import argparse
import collections
import os
import re
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
from extract_ui_strings import is_html_like, merge_string_literals, strip_java_comments  # noqa: E402

UI_METHODS = re.compile(
    r"\b(setText|setTitle|setToolTipText|setDescription|setMessage|setStatusText|"
    r"createTitledBorder|showError|showInfo|showWarning|showMessage|showConfirm|"
    r"showYesNo|showInput|showChoice|showDetails|setName|addTab|insertTab)\s*\(")
UI_CTOR = re.compile(
    r"new\s+[A-Za-z_][A-Za-z0-9_]*(?:Label|Button|CheckBox|RadioButton|ToggleButton|"
    r"MenuItem|CheckBoxMenuItem|RadioButtonMenuItem|Menu|Tab|Dialog|Window|Frame|"
    r"TitledBorder|ToolTip|TextField|TextArea)\s*\(")
STR = re.compile(r'"((?:[^"\\]|\\.)*)"')


def _split_args(text: str, open_paren: int) -> list[str]:
    i = open_paren + 1
    depth = 1
    in_str = False
    esc = False
    buf: list[str] = []
    args: list[str] = []
    while i < len(text) and depth > 0:
        ch = text[i]
        if in_str:
            buf.append(ch)
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = False
        else:
            if ch == '"':
                in_str = True
                buf.append(ch)
            elif ch == "(":
                depth += 1
                buf.append(ch)
            elif ch == ")":
                depth -= 1
                if depth == 0:
                    args.append("".join(buf))
                    break
                buf.append(ch)
            elif ch == "," and depth == 1:
                args.append("".join(buf))
                buf = []
            else:
                buf.append(ch)
        i += 1
    return args


def _split_plus(expr: str) -> list[str]:
    parts: list[str] = []
    buf: list[str] = []
    depth = 0
    in_str = False
    esc = False
    for ch in expr:
        if in_str:
            buf.append(ch)
            if esc:
                esc = False
            elif ch == "\\":
                esc = True
            elif ch == '"':
                in_str = False
        else:
            if ch == '"':
                in_str = True
                buf.append(ch)
            elif ch in "([{":
                depth += 1
                buf.append(ch)
            elif ch in ")]}":
                depth -= 1
                buf.append(ch)
            elif ch == "+" and depth == 0:
                parts.append("".join(buf))
                buf = []
            else:
                buf.append(ch)
    parts.append("".join(buf))
    return parts


def _decode_java_literal(raw: str) -> str:
    out: list[str] = []
    i = 0
    simple = {"n": "\n", "r": "\r", "t": "\t", "b": "\b", "f": "\f",
              '"': '"', "'": "'", "\\": "\\"}
    while i < len(raw):
        ch = raw[i]
        if ch == "\\" and i + 1 < len(raw):
            nxt = raw[i + 1]
            if nxt == "u" and i + 5 < len(raw):
                try:
                    out.append(chr(int(raw[i + 2:i + 6], 16)))
                    i += 6
                    continue
                except ValueError:
                    pass
            out.append(simple.get(nxt, nxt))
            i += 2
            continue
        out.append(ch)
        i += 1
    return "".join(out)


def analyze_expression(expr: str):
    expr = expr.strip()
    if '"' not in expr:
        return None
    parts = _split_plus(expr)
    if len(parts) < 2:
        return None
    segs: list[tuple[str, str]] = []  # ('lit', raw) or ('dyn', source)
    for part in parts:
        p = part.strip()
        m = STR.fullmatch(p)
        if m:
            raw = m.group(1)
            if segs and segs[-1][0] == "lit":
                segs[-1] = ("lit", segs[-1][1] + raw)
            else:
                segs.append(("lit", raw))
        else:
            if not p:
                continue
            if segs and segs[-1][0] == "dyn":
                continue
            segs.append(("dyn", p))
    if not any(k == "dyn" for k, _ in segs) or not any(k == "lit" for k, _ in segs):
        return None
    decoded: list[tuple[str, str]] = []
    for kind, val in segs:
        if kind == "lit":
            txt = _decode_java_literal(val)
            if any(c in txt for c in "\n\r\t"):
                return None
            if is_html_like(txt):
                return None
            decoded.append(("lit", txt))
        else:
            decoded.append(("dyn", val))
    alpha = sum(ch.isalpha() for k, t in decoded if k == "lit" for ch in t)
    if alpha < 4:
        return None
    # normalized: literals as text, dynamic runs as None
    norm = tuple(None if k == "dyn" else t for k, t in decoded)
    return norm, decoded


def _java_regex_escape(value: str) -> str:
    """Escape Java regex metacharacters without escaping spaces/hyphens."""
    return re.sub(r"([\\.^$|?*+()\[\]{}])", r"\\\1", value)


def _norm_to_tables(norm):
    template_parts = []
    regex_parts = []
    expected = 0
    for v in norm:
        if v is None:
            template_parts.append("{" + str(expected) + "}")
            expected += 1
            regex_parts.append("(.*?)")
        else:
            template_parts.append(v)
            regex_parts.append(_java_regex_escape(v))
    return "".join(template_parts), "".join(regex_parts)


def _escape_tsv(s: str) -> str:
    return s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")


def extract(sources: list[str], min_count: int = 1):
    counts: collections.Counter = collections.Counter()
    sources_map: dict = {}
    samples: dict = {}
    examples: dict = {}
    for root in sources:
        root_path = Path(root)
        for dp, _dn, fn in os.walk(root_path):
            rp = dp.replace("\\", "/")
            if any(x in rp for x in ("/test/", "/tests/", "/build/", "/.gradle/")):
                continue
            for f in fn:
                if not f.endswith(".java"):
                    continue
                p = os.path.join(dp, f)
                try:
                    text = Path(p).read_text(encoding="utf-8", errors="ignore")
                except OSError:
                    continue
                text = merge_string_literals(strip_java_comments(text))
                seen = set()
                for regex in (UI_METHODS, UI_CTOR):
                    for m in regex.finditer(text):
                        par = text.find("(", m.start())
                        if par < 0:
                            continue
                        for arg in _split_args(text, par):
                            res = analyze_expression(arg)
                            if not res:
                                continue
                            norm, _decoded = res
                            if norm in seen:
                                continue
                            seen.add(norm)
                            counts[norm] += 1
                            line = text[:m.start()].count("\n") + 1
                            try:
                                rel = str(Path(p).resolve().relative_to(root_path.resolve()))
                            except ValueError:
                                rel = p
                            sources_map.setdefault(norm, f"{rel}:{line}")
                            samples.setdefault(norm, re.sub(r"\s+", " ", arg).strip()[:200])
    rows = []
    for norm, n in counts.most_common():
        if n < min_count:
            continue
        template, regex = _norm_to_tables(norm)
        rows.append((n, template, regex, samples[norm], sources_map[norm]))
    return rows


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__,
                                 formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("sources", nargs="+")
    ap.add_argument("-o", "--out", type=Path, default=None)
    ap.add_argument("--min-count", type=int, default=1)
    args = ap.parse_args(argv)
    rows = extract(args.sources, args.min_count)
    lines = ["count\ttemplate\tregex\texample\tsource"]
    for n, template, regex, example, source in rows:
        lines.append("\t".join(_escape_tsv(x) for x in
                               (str(n), template, regex, example, source)))
    text = "\n".join(lines) + "\n"
    if args.out:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(text, encoding="utf-8")
        print(f"Wrote {len(rows)} dynamic templates to {args.out}")
    else:
        sys.stdout.write(text)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
