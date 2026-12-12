"""WER por frase dos capítulos gerados pelo MmsHostTest (engine:tts), usando as linhas do tempo gravadas ao lado do WAV.
Uso: python3 chapter_wer.py <pasta com capitulo-<iso>.wav> <pasta do modelo Whisper small do sherpa-onnx>
É uma conferência automática (Whisper-small-int8), não uma avaliação auditiva."""
import sherpa_onnx, soundfile as sf, json, sys, re
OUT, A = sys.argv[1], sys.argv[2]
REF = {
 "fr": ["Chapitre premier","En 1815, M. Dupont habitait une petite maison près de la rivière.","Chaque matin, il marchait jusqu'au village.","Le soir, il lisait trois pages, puis il éteignait la lampe."],
 "en": ["Chapter one","In 1815, Mr. Hale lived in a small house near the river.","Every morning he walked to the village.","In the evening he read three pages, and then he put out the lamp."],
 "de": ["Erstes Kapitel","Im Jahr 1815 wohnte Herr Brandt in einem kleinen Haus am Fluss.","Jeden Morgen ging er ins Dorf.","Abends las er drei Seiten, dann löschte er die Lampe."],
 "es": ["Capítulo primero","En 1815, el Sr. Vega vivía en una casa pequeña junto al río.","Cada mañana caminaba hasta el pueblo.","Por la noche leía tres páginas y luego apagaba la lámpara."],
 "pt": ["Capítulo primeiro","Em 1815, o Sr. Lima morava numa casa pequena perto do rio.","Toda manhã ele caminhava até a vila.","À noite lia três páginas e depois apagava a lamparina."],
}
ISO={"fr":"fra","en":"eng","de":"deu","es":"spa","pt":"por"}
# equivalências de leitura (a ASR escreve "Mr."/"Sr."/algarismos ou por extenso)
EQ=[(r"\bmonsieur\b","m"),(r"\bmister\b","mr"),(r"\bsenhor\b","sr"),(r"\bseñor\b","sr"),(r"\bherr\b","herr"),(r"\b1\b","one|primero|primeiro|premier|erstes")]
def norm(t):
    t=re.sub(r"[^\w\s]"," ",t.lower()); return t.split()
def wer(r,h):
    d=list(range(len(h)+1))
    for i in range(1,len(r)+1):
        p,d[0]=d[0],i
        for j in range(1,len(h)+1):
            p,d[j]=d[j],min(d[j]+1,d[j-1]+1,p+(r[i-1]!=h[j-1]))
    return d[len(h)]
tot_e=tot_n=0
for lang,refs in REF.items():
    rec = sherpa_onnx.OfflineRecognizer.from_whisper(encoder=f"{A}/small-encoder.int8.onnx", decoder=f"{A}/small-decoder.int8.onnx", tokens=f"{A}/small-tokens.txt", language=lang, task="transcribe", num_threads=4)
    f=f"{OUT}/capitulo-{ISO[lang]}.wav"; a,sr=sf.read(f,dtype="float32"); tl=json.load(open(f+".timeline.json"))
    e=n=0
    for c,ref in zip(tl["cues"],refs):
        seg=a[int(c["fromMs"]*sr/1000):int(c["toMs"]*sr/1000)]
        s=rec.create_stream(); s.accept_waveform(sr,seg); rec.decode_stream(s)
        h=norm(s.result.text); r=norm(ref)
        # abreviações e título: não contam como erro se a ASR escreveu a forma expandida/abreviada
        sub={"mr":"mister","m":"monsieur","sr":"senhor" if lang=="pt" else "señor"}
        h=[sub.get(w,w) if w in ("mr","m","sr") else w for w in h]; r=[sub.get(w,w) if w in ("mr","m","sr") else w for w in r]
        e+=wer(r,h); n+=len(r)
    print(f"{lang}: WER por frase {e/n*100:.0f}% ({e}/{n} palavras)")
    tot_e+=e; tot_n+=n
print(f"total {tot_e/tot_n*100:.0f}% ({tot_e}/{tot_n})")
