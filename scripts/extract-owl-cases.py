#!/usr/bin/env python3
"""Zieht Ausdrucks-Testfälle aus upstream LangTest.kt (MIT, SimonSchubert/omalauncher).
Aufruf: python3 -I scripts/extract-owl-cases.py <LangTest.kt> native/crates/kitty-owl/tests/fixtures/upstream-cases.json"""
import json, re, sys
src = open(sys.argv[1]).read()

def kstr(s, i):
    """Kotlin-String ab s[i]=='"' lesen; gibt (wert, ende) oder None."""
    if s.startswith('"""', i):
        j = s.index('"""', i + 3)
        return s[i+3:j].replace("${'$'}", "$"), j + 3
    out, j = [], i + 1
    while j < len(s):
        c = s[j]
        if c == '\\':
            n = s[j+1]
            out.append({'n': '\n', 't': '\t', '"': '"', '\\': '\\', '$': '$', "'": "'", 'r': '\r'}.get(n, None) or ('\\' + n))
            if n == 'u':
                out[-1] = chr(int(s[j+2:j+6], 16)); j += 6; continue
            j += 2; continue
        if c == '"':
            return ''.join(out).replace("${'$'}", "$"), j + 1
        if s.startswith("${'$'}", j):
            out.append('$'); j += 6; continue
        if c == '$':
            return None  # Kotlin-Template, nicht auflösbar
        out.append(c); j += 1
    return None

consts = []
for m in re.finditer(r'val (\w+) = "', src):
    r = kstr(src, m.end() - 1)
    if r: consts.append((m.start(), m.group(1), r[0]))

def const(name, pos):
    """Die nächste Definition davor, sonst eine Klassen-Konstante dahinter."""
    before = [c for c in consts if c[1] == name and c[0] < pos]
    if before: return before[-1][2]
    after = [c for c in consts if c[1] == name]
    return after[0][2] if after else None

LANGS = {"GERMAN": "de", "GERMANY": "de", "ENGLISH": "en", "US": "en", "UK": "en", "FRENCH": "fr", "ROOT": "en"}
def lang_at(pos):
    start = src.rfind("@Test", 0, pos)
    seg = src[start:pos]
    found = list(re.finditer(r'Locale\.(?:forLanguageTag\("([\w-]+)"\)|([A-Z]+)\b)', seg))
    if not found: return "en"
    m = found[-1]
    return (m.group(1) or "").split("-")[0] or LANGS.get(m.group(2), "en")

cases, skipped = [], 0
for m in re.finditer(r'assertEquals\(\s*"', src):
    exp = kstr(src, m.end() - 1)
    if not exp: skipped += 1; continue
    rest = src[exp[1]:]
    mm = re.match(r'\s*,\s*text\(\s*"', rest)
    if not mm: continue
    i = exp[1] + mm.end() - 1
    e = kstr(src, i)
    if not e: skipped += 1; continue
    after = src[e[1]:]
    decls = ""
    if after.lstrip().startswith(','):
        a = after.lstrip()[1:].lstrip()
        if a.startswith('"'):
            d = kstr(a, 0)
            if not d: skipped += 1; continue
            decls = d[0]; tail = a[d[1]:]
        else:
            nm = re.match(r'(\w+)', a)
            c = nm and const(nm.group(1), m.start())
            if c is None: skipped += 1; continue
            decls = c; tail = a[nm.end():]
        if not tail.lstrip().startswith(')'): skipped += 1; continue
    elif not after.lstrip().startswith(')'):
        skipped += 1; continue
    line = src[:m.start()].count('\n') + 1
    cases.append({"line": line, "expr": e[0], "decls": decls, "want": exp[0], "lang": lang_at(m.start())})
json.dump(cases, open(sys.argv[2], 'w'), ensure_ascii=False, indent=0)
print(len(cases), "fälle,", skipped, "übersprungen")
