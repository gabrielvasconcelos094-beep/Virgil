#!/usr/bin/env python3
"""Repontua as respostas salvas do Gemma (results/inflected*.json) com a MESMA regra do Bergamot
(palavra inteira, pontuação removida, hífen separa clíticos) e compara marcas de português
europeu nas respostas dos dois motores. Não roda modelo nenhum; só lê os JSON de results/."""
import json, os, re, unicodedata
H = os.path.dirname(os.path.abspath(__file__))
def norm(s): return "".join(c for c in unicodedata.normalize("NFD", s.lower()) if unicodedata.category(c) != "Mn")
def ok(out, exp):
    nw = " ".join(norm(re.sub(r"[.,;:!?]", " ", out)).split())
    return any(norm(e) == nw or norm(e) in nw.replace("-", " ").split() for e in exp)
src = open(os.path.join(H, "bench_inflected.py"), encoding="utf-8").read()
main = eval(src.split("CASES = ")[1].split("\n]\n")[0] + "\n]")
held = json.load(open(os.path.join(H, "testset_heldout.json"), encoding="utf-8"))
G, B = [], []
for name, f, cases, bf in [("12 casos", "inflected.json", main, "bergamot.main.beam4.json"),
                           ("16 casos", "inflected.heldout.json", held, "bergamot.heldout.beam4.json")]:
    rows = json.load(open(os.path.join(H, "results", f)))["tgemma4b/flexionada"]["rows"]
    G += [r["out"] for r in rows]
    print(name, "Gemma (regra comum):", sum(ok(r["out"], c["expected"]) for r, c in zip(rows, cases)), "/", len(cases))
    bc = json.load(open(os.path.join(H, "results", bf)))["cases"]
    B += [(c["extracted"], c["target"]) for c in bc]
    print(name, "Bergamot beam 4, extraída:", sum(c["extracted_ok"] for c in bc), "/", len(bc))
CL = r"\w+-(?:te|lhe|lo|la|los|las|me|se|to|lho|nos)\b"
def flag(t):
    m = (re.search(r"\b(est\w+|tem estado|tinha estado)\s+a\s+\w+(?:ar|er|ir|or)\b", t, re.I) or re.search(CL, t, re.I)
         or re.search(r"\b(autocarro|ecrã|comboio|pequeno-almoço|tarte)\b|\w+-lhe-ia\b|\ba ti\b", t, re.I))
    return m.group(0) if m else None
for nome, L in [("Gemma, resposta", G), ("Bergamot, palavra extraída", [b[0] for b in B]), ("Bergamot, frase", [b[1] for b in B])]:
    print(f"marcas europeias, {nome}: {sum(1 for t in L if flag(t))}/{len(L)}")
