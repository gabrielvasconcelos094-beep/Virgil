#!/usr/bin/env python3
"""Roda no Android (aparelho ou emulador ligado ao adb) os testes que normalmente rodam na JVM do computador.

Por que existe: a JVM tem métodos e opções de expressão regular que o Android não tem. Dois erros graves da 1.4 passavam em
todos os testes e só apareciam no aparelho (importar EPUB no Android 9 a 12; análise de dificuldade em qualquer versão).

Uso:  python3 tools/testes-no-aparelho.py [--abi x86_64] [--so-compilar | --so-rodar] [módulo ...]
Os testes que dependem de recursos do Robolectric, de arquivos do computador ou de bibliotecas nativas de desktop ficam de fora.
"""
import os, pathlib, re, shutil, subprocess, sys

RAIZ = pathlib.Path(__file__).resolve().parent.parent
ADB = os.path.join(os.environ.get("ANDROID_HOME", "/root/android-sdk"), "platform-tools", "adb")
# módulo Android que hospeda -> módulos cujos testes entram nele (os módulos só-JVM não geram APK)
MODULOS = {
    "core/data": ["core/data", "core/model", "engine/srs"],
    "core/database": ["core/database"],
    "engine/analysis": ["engine/analysis", "core/text"],
    "engine/books": ["engine/books"],
    "engine/dictionary": ["engine/dictionary"],
    "engine/translation": ["engine/translation", "core/modelpack"],
    "engine/audio": ["engine/audio", "engine/tts"],
}
FORA = re.compile(r"HostTest|RealBooks|CorpusEvaluation|RealFile|RealDig|RealDictionary|MigrationTest|PackDownloaderTest")


def adaptar(texto):
    texto = re.sub(r"^import org\.robolectric.*\n", "", texto, flags=re.M)
    texto = re.sub(r"^@RunWith\(RobolectricTestRunner::class\).*\n|^@Config\(.*\)\n|^@GraphicsMode.*\n|^@org\.robolectric.*\n", "", texto, flags=re.M)
    # imagens de teste: o java.awt só existe no computador
    texto = re.sub(r"^import (java\.awt|javax\.imageio)\..*\n", "", texto, flags=re.M)
    texto = re.sub(r"ImageIO\.write\(BufferedImage\((\w+), (\w+), BufferedImage\.TYPE_INT_RGB\), \"(png|jpg)\", it\)",
                   lambda m: f"android.graphics.Bitmap.createBitmap({m[1]}, {m[2]}, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.{'PNG' if m[3] == 'png' else 'JPEG'}, 90, it)", texto)
    # nomes de teste entre crases: o formato DEX antigo não aceita espaços nem pontuação
    return re.sub(r"fun `([^`]+)`", lambda m: "fun `" + re.sub(r"\W+", "_", m.group(1)) + "`", texto)


def main():
    args = sys.argv[1:]
    abi = args.pop(args.index("--abi") + 1) if "--abi" in args else None
    if "--abi" in args: args.remove("--abi")
    so_compilar, so_rodar = "--so-compilar" in args, "--so-rodar" in args
    args = [a for a in args if not a.startswith("--")]
    alvos = args or list(MODULOS)
    for alvo in [] if so_rodar else alvos:
        destino = RAIZ / alvo / "build/device-tests"
        shutil.rmtree(destino, ignore_errors=True)
        for origem in MODULOS[alvo]:
            for f in (RAIZ / origem / "src/test/kotlin").rglob("*.kt"):
                if FORA.search(f.name): continue
                texto = adaptar(f.read_text())
                if "robolectric" in texto.lower(): print("fora (usa o Robolectric diretamente):", f.name); continue
                out = destino / origem.replace("/", "_") / f.name
                out.parent.mkdir(parents=True, exist_ok=True); out.write_text(texto)
    gradle = ["./gradlew", "-Pvirgil.deviceTests", "--continue", "-q"] + ([f"-Pvirgil.abi={abi}"] if abi else [])
    gradle += [":" + a.replace("/", ":") + ":assembleDebugAndroidTest" for a in alvos] + os.environ.get("GRADLE_ARGS", "").split()
    falhou = not so_rodar and subprocess.run(gradle, cwd=RAIZ).returncode != 0
    if so_compilar: return falhou
    for alvo in alvos:
        apks = list((RAIZ / alvo / "build/outputs/apk/androidTest/debug").glob("*.apk"))
        if not apks: print(f"{alvo}: SEM APK"); falhou = True; continue
        subprocess.run([ADB, "install", "-r", "-t", "-g", str(apks[0])], check=True, capture_output=True)
        pacote = "app.virgil." + alvo.replace("/", ".") + ".test"
        saida = subprocess.run([ADB, "shell", "am", "instrument", "-w", "-e", "timeout_msec", "120000", f"{pacote}/androidx.test.runner.AndroidJUnitRunner"], capture_output=True, text=True).stdout
        ok = re.search(r"^OK \((\d+) test", saida, re.M)
        print(f"{alvo}: {'OK, ' + ok.group(1) + ' testes' if ok else 'FALHOU'}", flush=True)
        if not ok: falhou = True; print(saida[-60000:])
        subprocess.run([ADB, "uninstall", pacote], capture_output=True)
    return falhou


if __name__ == "__main__": sys.exit(1 if main() else 0)
