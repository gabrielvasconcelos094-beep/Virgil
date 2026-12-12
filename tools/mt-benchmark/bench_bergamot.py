#!/usr/bin/env python3
"""Mede o Bergamot (Marian) como motor de tradução de palavra em contexto, no mesmo conjunto de
12 casos de bench_inflected.py.

O Bergamot traduz a FRASE e devolve uma matriz de alinhamento entre sub-palavras de origem e de
destino. A palavra tocada é traduzida pelas sub-palavras de destino alinhadas a ela. Isto NÃO é a
mesma métrica do bench_inflected (lá o modelo responde só pela palavra): aqui há dois números,
(a) a forma esperada aparece na tradução da frase; (b) a forma esperada é exatamente o que o
alinhamento extrai para a palavra tocada. Só (b) é comparável ao "9/12" do prompt do Gemma.

Uso: bench_bergamot.py --module DIR_COM__bergamot.so --models DIR_COM_PASTAS_xx-yy --out results/bergamot.json
(modelos: baixados de models.json da Mozilla; não são versionados aqui.)
"""
import argparse, glob, json, os, sys, time, unicodedata

ap = argparse.ArgumentParser()
ap.add_argument("--module", required=True)
ap.add_argument("--models", required=True)
ap.add_argument("--out", default="results/bergamot.json")
ap.add_argument("--threads", type=int, default=1)
ap.add_argument("--beam", type=int, default=4, help="beam 1 (padrão do Firefox) corrompe palavras com o atalho léxico; 4 corrige")
ap.add_argument("--cases", help="JSON com outra lista de casos (ex.: testset_heldout.json)")
a = ap.parse_args()
sys.path.insert(0, a.module)
import _bergamot as B  # noqa: E402

HERE = os.path.dirname(os.path.abspath(__file__))
src = open(os.path.join(HERE, "bench_inflected.py"), encoding="utf-8").read()
CASES = eval(src.split("CASES = ")[1].split("\n]\n")[0] + "\n]")

if a.cases:
    CASES = json.load(open(a.cases, encoding="utf-8"))

# palavras de origem tocadas (separadas, para expressões de várias palavras)
TAP = {"steht ... auf": ["steht", "auf"], "took off": ["took", "off"],
       "had been working": ["had", "been", "working"]}

def norm(s):
    return "".join(c for c in unicodedata.normalize("NFD", s.lower()) if unicodedata.category(c) != "Mn")

def cfg(d):
    m = glob.glob(d + "/model.*.bin")[0]; l = glob.glob(d + "/lex.*.bin")[0]; v = glob.glob(d + "/vocab.*.spm")[0]
    return (f"relative-paths: false\nmodels: [{m}]\nvocabs: [{v}, {v}]\nshortlist: [{l}, false]\nbeam-size: {a.beam}\n"
            "normalize: 1.0\nword-penalty: 0\nmax-length-break: 128\nmini-batch-words: 1024\nworkspace: 128\n"
            f"max-length-factor: 2.0\nskip-cost: true\ncpu-threads: 0\nquiet: true\nquiet-translation: true\n"
            "gemm-precision: int8shiftAlphaAll\nalignment: soft\n")

sc = B.ServiceConfig(); sc.numWorkers = a.threads
svc = B.Service(sc)
models = {}
def model(pair):
    if pair not in models:
        models[pair] = svc.modelFromConfig(cfg(os.path.join(a.models, pair)))
    return models[pair]

opts = B.ResponseOptions(); opts.alignment = True; opts.qualityScores = False

def run(lang, sentence):
    if lang == "en":
        return svc.translate(model("en-pt"), B.VectorString([sentence]), opts)[0]
    return svc.pivot(model(lang + "-en"), model("en-pt"), B.VectorString([sentence]), opts)[0]

def toks(at, s):
    return [at.word(s, i) for i in range(at.numWords(s))]

def spans(at, s):
    out = []
    for i in range(at.numWords(s)):
        r = at.wordAsByteRange(s, i)
        out.append((r.begin, r.end))
    return out

def extract(resp, sentence, tapwords, thr):
    """Sub-palavras de origem que cobrem a(s) palavra(s) tocada(s) -> sub-palavras de destino alinhadas
    -> expandidas até a palavra inteira de destino (sub-palavra sem espaço inicial continua a anterior)."""
    s_t = toks(resp.source, 0); t_t = toks(resp.target, 0)
    src = resp.source.text; s_sp = spans(resp.source, 0)
    want = []
    for w in tapwords:
        k = src.find(w)
        if k >= 0: want.append((k, k + len(w.encode("utf-8")) if False else k + len(w)))
    # offsets em bytes (texto ASCII/latim: converte para bytes)
    sb = src.encode("utf-8")
    bw = []
    for w in tapwords:
        k = sb.find(w.encode("utf-8"))
        if k >= 0: bw.append((k, k + len(w.encode("utf-8"))))
    tap = [i for i, (b0, e0) in enumerate(s_sp) if any(b0 < e and e0 > b for b, e in bw)]
    al = resp.alignments[0]  # [alvo][origem]
    chosen = set()
    for j in range(len(t_t)):
        row = al[j] if j < len(al) else []
        if not tap or not row: continue
        best = max(range(len(row)), key=lambda k: row[k])
        mass = sum(row[k] for k in tap if k < len(row))
        if best in tap or mass >= thr: chosen.add(j)
    # expande até a palavra inteira de destino
    full = set()
    for j in chosen:
        i = j
        while i > 0 and not t_t[i].startswith(" ") and t_t[i] != "": i -= 1
        k = j + 1
        while k < len(t_t) and not t_t[k].startswith(" ") and t_t[k] not in ("", ".", ",", ";", ":", "!", "?"): k += 1
        full.update(range(i, k))
    words, cur, prev = [], "", None
    for j in sorted(full):
        w = t_t[j]
        if prev is not None and j == prev + 1 and not w.startswith(" "): cur += w
        else:
            if cur: words.append(cur)
            cur = w.strip()
        prev = j
    if cur: words.append(cur)
    return " ".join(w.strip(".,;:!?") for w in words), tap, s_t, t_t

res = []; hit_a = hit_b = 0; tt = 0.0
for c in CASES:
    lang, sent = c["lang"], c["sentence"]
    tapwords = TAP.get(c["word"]) or [w for w in c["word"].replace("...", " ").split()]
    t = time.time(); r = run(lang, sent); dt = time.time() - t; tt += dt
    full = r.target.text
    ex = [norm(e) for e in c["expected"]]
    a_ok = any(e in norm(full) for e in ex)
    word, tap, s_t, t_t = extract(r, sent, tapwords, 0.3)
    nw = norm(word)
    b_ok = any(e == nw or e in nw.replace("-", " ").split() for e in ex)  # clítico com hífen conta (levanta-se ~ levanta)
    hit_a += a_ok; hit_b += b_ok
    res.append({"lang": lang, "sentence": sent, "word": c["word"], "target": full, "extracted": word,
                "expected": c["expected"], "in_sentence": a_ok, "extracted_ok": b_ok,
                "aligned_tokens_found": len(tap), "seconds": round(dt, 3)})
    print(("A" if a_ok else "-") + ("B" if b_ok else "-"), lang, f"{dt:.2f}s", c["word"], "=>", repr(word), "|", full)
print(f"\n(a) forma esperada na frase traduzida: {hit_a}/{len(CASES)}   (b) extraída pelo alinhamento: {hit_b}/{len(CASES)}   total {tt:.2f}s")
os.makedirs(os.path.dirname(os.path.abspath(a.out)), exist_ok=True)
json.dump({"cases": res, "in_sentence": hit_a, "extracted": hit_b, "n": len(CASES), "seconds": round(tt, 3)},
          open(a.out, "w"), ensure_ascii=False, indent=1)
