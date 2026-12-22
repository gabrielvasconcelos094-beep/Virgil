#!/usr/bin/env python3
"""Compila com o ICU (o motor de expressões regulares do Android) todas as expressões escritas no código do Virgil.

O Java do computador aceita coisas que o Android recusa, como (?U) e um "}" solto: o teste passa e o aparelho falha.
Requer a biblioteca libicui18n do sistema (Debian/Ubuntu: libicu). Uso: python3 tools/verificar-regex.py
"""
import ctypes, ctypes.util, glob, os, pathlib, re, sys

RAIZ = pathlib.Path(__file__).resolve().parent.parent
libs = sorted(glob.glob("/usr/lib/*/libicui18n.so.*")) or [ctypes.util.find_library("icui18n")]
if not libs[0]: sys.exit("libicui18n não encontrada")
versao = re.search(r"\.so\.(\d+)", libs[-1])[1]
abrir = getattr(ctypes.CDLL(libs[-1]), f"uregex_open_{versao}"); abrir.restype = ctypes.c_void_p

def erro(p):
    b = p.encode("utf-16-le"); st = ctypes.c_int(0)
    abrir(ctypes.create_string_buffer(b + b"\0\0"), len(b) // 2, 0, None, ctypes.byref(st))
    return st.value if st.value > 0 else 0

LIT = r'"""(?P<r>.*?)"""(?!")|"(?P<s>(?:[^"\\\n]|\\.)*)"'
def valor(m):
    t = m.group("r")
    if t is None: t = re.sub(r"\\(u[0-9a-fA-F]{4}|.)", lambda e: {"n": "\n", "t": "\t", "r": "\r"}.get(e[1]) or (chr(int(e[1][1:], 16)) if e[1][0] == "u" and len(e[1]) == 5 else e[1]), m.group("s"))
    # trechos montados em tempo de execução: qualquer letra serve para conferir a sintaxe do resto
    return re.sub(r"\$\{[^}]*\}|\$[A-Za-z_]\w*", "a", t)

assert erro("(?U)a") and erro("a}") and not erro(r"\bçã\w+")
total = ruins = 0
for f in sorted(RAIZ.glob("*/**/src/main/**/*.kt")):
    if "third_party" in f.parts or "build" in f.relative_to(RAIZ).parts: continue
    t = f.read_text()
    achados = [m for c in re.finditer(r"(?:\bRegex|Pattern\.compile|unicodeWords)\(\s*(?:setOf\()?", t) if (m := re.compile(LIT, re.S).match(t, c.end()))]
    achados += [m for m in re.finditer(LIT, t, re.S) if t[m.end():m.end() + 9] == ".toRegex("]
    for c in re.finditer(r"\brx\(", t):   # LanguageResources: várias por chamada
        i = c.end()
        while m := re.compile(r"\s*(?://[^\n]*\s*)*(?:" + LIT + r")\s*,?", re.S).match(t, i): achados.append(m); i = m.end()
    for m in achados:
        total += 1
        p = valor(m); i = m.end()
        while c := re.compile(r"\s*\+\s*(?:" + LIT + ")", re.S).match(t, i): p += valor(c); i = c.end()   # "a" + "b"
        if p == "(?U)a": continue   # a sonda que descobre em que motor o app está
        if e := erro(p): ruins += 1; print(f"{f.relative_to(RAIZ)}:{t.count(chr(10), 0, m.start()) + 1}: erro {e}: {p[:120]}")
    for c in re.finditer(r"(?:\bRegex|Pattern\.compile)\((?!\s*\")", t):
        print("conferir à mão:", f"{f.relative_to(RAIZ)}:{t.count(chr(10), 0, c.start()) + 1}", t[c.start():c.start() + 90].split(chr(10))[0])
print(f"{total} expressões, {ruins} recusadas pelo ICU {versao}")
sys.exit(1 if ruins else 0)
