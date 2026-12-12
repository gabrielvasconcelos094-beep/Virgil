#!/usr/bin/env python3
"""Compara o prompt atual da tradução de palavra em contexto com uma variante que pede a forma
flexionada (allé -> "fui", não "ir"). Usa llama-server real, decodificação gulosa.

Uso: python3 bench_inflected.py --server /caminho/llama-server --model hymt2:hymt=/m/x.gguf --out results/inflected.json
Acerto = a saída contém alguma das formas esperadas (sem acento/caixa). Conjunto pequeno de propósito:
mede a tendência (lema x forma), não é um benchmark de qualidade geral.
"""
import argparse, json, os, sys, unicodedata
sys.path.insert(0, os.path.dirname(__file__))
from bench import start, run, LANG_EN, LANG_CODE_TG  # noqa: E402

CASES = [
    {"lang": "fr", "sentence": "Hier, je suis allé au marché avec ma sœur.", "word": "allé", "expected": ["fui"], "lemma": ["ir"]},
    {"lang": "fr", "sentence": "Elle a mangé toute la tarte avant le dîner.", "word": "mangé", "expected": ["comeu"], "lemma": ["comer"]},
    {"lang": "fr", "sentence": "Nous aurions voulu rester plus longtemps.", "word": "voulu", "expected": ["quisemos", "querido", "queríamos", "gostaríamos"], "lemma": ["querer"]},
    {"lang": "de", "sentence": "Er steht jeden Morgen um sechs Uhr auf.", "word": "steht ... auf", "expected": ["levanta", "acorda"], "lemma": ["levantar", "acordar"]},
    {"lang": "de", "sentence": "Wir haben gestern lange geschlafen.", "word": "geschlafen", "expected": ["dormimos"], "lemma": ["dormir"]},
    {"lang": "es", "sentence": "Ayer me lo dijeron en la oficina.", "word": "dijeron", "expected": ["disseram"], "lemma": ["dizer"]},
    {"lang": "es", "sentence": "Quiero dártelo mañana, si puedo.", "word": "dártelo", "expected": ["dar", "dar-lhe", "dar para você", "dar a você", "te dar"], "lemma": []},
    {"lang": "it", "sentence": "Ieri sono andati al mare con gli amici.", "word": "andati", "expected": ["foram"], "lemma": ["ir"]},
    {"lang": "it", "sentence": "Non me l'ha detto nessuno.", "word": "detto", "expected": ["disse", "dito"], "lemma": ["dizer"]},
    {"lang": "en", "sentence": "The plane took off an hour late.", "word": "took off", "expected": ["decolou"], "lemma": ["decolar"]},
    {"lang": "en", "sentence": "She had been working there for years.", "word": "had been working", "expected": ["trabalhava", "vinha trabalhando", "estava trabalhando", "havia trabalhado", "tinha trabalhado"], "lemma": []},
    {"lang": "en", "sentence": "They were laughing at the joke.", "word": "laughing", "expected": ["riam", "rindo"], "lemma": ["rir"]},
]

def norm(s):
    return "".join(c for c in unicodedata.normalize("NFD", s.lower()) if unicodedata.category(c) != "Mn")

def current(family, lang, sentence, word):
    n, c = LANG_EN[lang], LANG_CODE_TG[lang]
    core = (f"In the sentence above, the {n} word or expression \"{word}\" is used in a specific sense. "
            f"Give the Brazilian Portuguese translation of \"{word}\" as used in this sentence. "
            "Output only the translation (one to three words), nothing else.")
    if family == "gemma":
        return f"You are a professional {n} ({c}) to Portuguese (pt-BR) translator.\nSentence: {sentence}\n" + core
    return f"Sentence: {sentence}\n" + core

def inflected(family, lang, sentence, word):
    n, c = LANG_EN[lang], LANG_CODE_TG[lang]
    core = (f"In the sentence above, find the {n} word or expression \"{word}\". "
            "Give the Brazilian Portuguese word or words that render it in the Portuguese translation of this sentence, "
            "keeping the tense, person, number and gender it has here (the inflected form, not the dictionary form or infinitive). "
            "Output only those Portuguese words (one to four), nothing else.")
    if family == "gemma":
        return f"You are a professional {n} ({c}) to Portuguese (pt-BR) translator.\nSentence: {sentence}\n" + core
    return f"Sentence: {sentence}\n" + core

SHOTS = (
    "Examples (note that the answer keeps the tense and person of the sentence, never the infinitive):\n"
    "Sentence: Hier soir, nous sommes rentrés tard. | Word: \"rentrés\" | Answer: voltamos\n"
    "Sentence: Sie hat mir gestern geholfen. | Word: \"geholfen\" | Answer: ajudou\n"
    "Sentence: They will be arriving soon. | Word: \"will be arriving\" | Answer: chegarão\n"
    "Sentence: Ellos no querían salir. | Word: \"querían\" | Answer: queriam\n")

def fewshot(family, lang, sentence, word):
    n, c = LANG_EN[lang], LANG_CODE_TG[lang]
    core = (SHOTS + f"Now the real one.\nSentence: {sentence} | Word: \"{word}\" ({n}) | Answer (Brazilian Portuguese, inflected as in the sentence, one to four words, nothing else):")
    if family == "gemma":
        return f"You are a professional {n} ({c}) to Portuguese (pt-BR) translator.\n" + core
    return core

VARIANTS = {"flexionada": inflected, "exemplos": fewshot}

def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--server", required=True)
    ap.add_argument("--model", action="append", required=True, help="nome:familia=caminho.gguf")
    ap.add_argument("--out", required=True)
    ap.add_argument("--cases", help="JSON com outra lista de casos (ex.: testset_heldout.json)")
    a = ap.parse_args()
    global CASES
    if a.cases:
        CASES = json.load(open(a.cases, encoding="utf-8"))
    result = {}
    for spec in a.model:
        nf, path = spec.split("=", 1)
        name, fam = nf.split(":")
        proc, _ = start(a.server, path, 18084, 4)
        try:
            for vname, fn in VARIANTS.items():
                rows, hit, lem = [], 0, 0
                for c in CASES:
                    out = run(fam, 18084, fn(fam, c["lang"], c["sentence"], c["word"]), 16)["out"]
                    o = norm(out)
                    ok = any(norm(e) in o for e in c["expected"])
                    isl = (not ok) and any(o.strip() == norm(l) for l in c["lemma"])
                    hit += ok; lem += isl
                    rows.append({"word": c["word"], "out": out, "ok": ok, "lemma": isl})
                    print(name, vname, c["word"], "->", out, "OK" if ok else ("LEMA" if isl else "-"), flush=True)
                result[f"{name}/{vname}"] = {"acertos": hit, "total": len(CASES), "lema": lem, "rows": rows}
        finally:
            proc.terminate(); proc.wait()
    os.makedirs(os.path.dirname(a.out) or ".", exist_ok=True)
    json.dump(result, open(a.out, "w"), ensure_ascii=False, indent=1)
    for k, v in result.items():
        print(k, f"{v['acertos']}/{v['total']} (lema: {v['lema']})")

if __name__ == "__main__":
    main()
