#!/usr/bin/env python3
"""Uma chamada por FRASE (todas as palavras de uma vez) contra uma chamada por PALAVRA, com llama-server real.
Mede acerto no alvo (mesmos 12 casos de bench_inflected.py) e tempo por frase. Amostra pequena: indica tendência.

Uso: python3 bench_batch.py --server /caminho/llama-server --model gemma:gemma=/m/x.gguf --out results/batch.json
"""
import argparse, json, os, re, sys, time
sys.path.insert(0, os.path.dirname(__file__))
import bench  # noqa: E402
from bench import start, wrap, post, LANG_EN, LANG_CODE_TG  # noqa: E402
from bench_inflected import CASES, norm, inflected  # noqa: E402

def call(family, port, prompt, n, cache):
    payload = {"prompt": wrap(family, prompt), "n_predict": n, "temperature": 0, "top_k": 1, "repeat_penalty": 1.05, "cache_prompt": cache}
    t0 = time.time(); r = post(port, payload)
    return r["content"].strip(), time.time() - t0

def batch_prompt(family, lang, sentence, words):
    n, c = LANG_EN[lang], LANG_CODE_TG[lang]
    core = (f"In the sentence above, give the Brazilian Portuguese rendering of each {n} word listed below, as it is used in the Portuguese translation of this sentence "
            "(keep tense, person, number and gender; never the infinitive or dictionary form). "
            "Answer with one line per word, in the format `word => portuguese`, nothing else.\nWords: " + ", ".join(words))
    if family == "gemma":
        return f"You are a professional {n} ({c}) to Portuguese (pt-BR) translator.\nSentence: {sentence}\n" + core
    return f"Sentence: {sentence}\n" + core

def content_words(sentence, target):
    ws = []
    for w in re.findall(r"[^\W\d_]+(?:['’][^\W\d_]+)?", sentence):
        if len(w) >= 3 and w not in ws: ws.append(w)
    parts = [p for p in target.replace("...", " ").split() if p]
    for p in parts:
        if p not in ws: ws.append(p)
    return ws

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--server", required=True); ap.add_argument("--model", action="append", required=True); ap.add_argument("--out", required=True)
    a = ap.parse_args(); result = {}
    for spec in a.model:
        nf, path = spec.split("=", 1); name, fam = nf.split(":")
        proc, _ = start(a.server, path, 18086, 4)
        try:
            rows = []; hit_b = hit_w = 0; t_b = t_w = 0.0; n_words = 0
            for c in CASES:
                ws = content_words(c["sentence"], c["word"]); n_words += len(ws)
                out, tb = call(fam, 18086, batch_prompt(fam, c["lang"], c["sentence"], ws), 12 * len(ws), True)
                tgt = norm(c["word"].split()[0]); line = next((l for l in out.splitlines() if norm(l).startswith(tgt)), "")
                ok_b = any(norm(e) in norm(line.split("=>")[-1]) for e in c["expected"])
                tw = 0.0; ok_w = False
                for w in ws:  # por palavra, com o cache de prefixo ligado (como no app)
                    o, t = call(fam, 18086, inflected(fam, c["lang"], c["sentence"], w), 16, True); tw += t
                    if w == c["word"].split()[0] or w == c["word"]: ok_w = any(norm(e) in norm(o) for e in c["expected"])
                if " " in c["word"]: ok_w = None  # expressão: só o modo em lote cobre
                hit_b += ok_b; hit_w += bool(ok_w); t_b += tb; t_w += tw
                rows.append({"word": c["word"], "palavras": len(ws), "lote": out, "ok_lote": ok_b, "ok_palavra": ok_w, "s_lote": round(tb, 2), "s_palavras": round(tw, 2)})
                print(name, c["word"], "lote:", "OK" if ok_b else "-", f"{tb:.1f}s", "| palavra:", ok_w, f"{tw:.1f}s ({len(ws)} chamadas)", flush=True)
            result[name] = {"acertos_lote": hit_b, "acertos_palavra": hit_w, "total": len(CASES), "s_lote_total": round(t_b, 1), "s_palavras_total": round(t_w, 1), "palavras": n_words, "rows": rows}
        finally:
            proc.terminate(); proc.wait()
    os.makedirs(os.path.dirname(a.out) or ".", exist_ok=True); json.dump(result, open(a.out, "w"), ensure_ascii=False, indent=1)
    for k, v in result.items(): print(k, {x: v[x] for x in v if x != "rows"})

if __name__ == "__main__":
    main()
