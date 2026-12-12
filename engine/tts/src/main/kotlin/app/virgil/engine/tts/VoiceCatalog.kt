package app.virgil.engine.tts

import app.virgil.core.model.Language
import app.virgil.core.modelpack.PackCatalog
import app.virgil.core.modelpack.PackFile
import app.virgil.core.modelpack.PackKind
import app.virgil.core.modelpack.PackManifest

/**
 * Vozes neurais opcionais (MMS-TTS da Meta, convertidas para ONNX), baixadas pelo usuário — nunca incluídas no app.
 * Cada entrada fixa a revisão exata do repositório e o SHA-256 de cada arquivo. Não existe MMS para italiano:
 * nesse idioma o áudio de capítulo só pode ser gerado com a voz do sistema.
 */
object VoiceCatalog : PackCatalog {
    const val ENGINE = "onnxruntime"
    const val LICENSE = "CC-BY-NC-4.0"
    const val LICENSE_NOTICE_PT =
        "As vozes MMS-TTS são da Meta (modelos facebook/mms-tts-*), sob a licença Creative Commons CC-BY-NC 4.0: uso não comercial, " +
            "com atribuição. Foram convertidas para ONNX por Xenova. O Virgil não inclui as vozes no aplicativo; elas são baixadas por " +
            "você, ficam só neste aparelho e a geração de áudio é toda local."

    private class V(val language: Language, val code: String, val revision: String, val model: Pair<Long, String>, val vocab: Pair<Long, String>, val config: String)

    private const val CONFIG_SIZE = 1656L
    private val voices = listOf(
        V(Language.EN_GB, "eng", "3f8955a2adbd6487ce57420620d4916de22b9dac", 114_258_806L to "cbfd1e634a7bd1fce6690176ab3bfdb2aeb3b3ed756591f85f654a6669cadd3d", 413L to "304f7e71c40d601f9b89d81904609512eebe96b2a941f0a251fc0c9f397bcc45", "57ec08764d2b37808462757cffc38125abdcc60ffc253aac30a36cc9ae63372e"),
        V(Language.FR, "fra", "c7aa283bf5b599d3c804e4accab07f6394a2b4ae", 114_263_414L to "429b27e1cc954d7da4b88e6c73933ad8c3dc033f941e9a04fd2091c1e7ceba41", 493L to "d11c7389cb4eec1237a964f18ed1973a47c8b6db6ad0726c065dd2ade6a9c5eb", "9f6c447c94d20ce39060d6daff88f63cc6bf7448ef0d30ce4f5f25ef3c87149f"),
        V(Language.DE, "deu", "b95ad64a0715453237dc47ed873235a0024b4275", 114_264_182L to "357747a6457b54bff5bee7952b69df5712e9412962058e4e1a3bb8317af33a08", 496L to "02d4fed38143de46776aec34d92e19d33a47fa8f3d4ba009fdd138a9569e4508", "4505834a2b0c3b5a5568bbcc37e8a7c0fa89034d989860b0fa7b69d119d19668"),
        V(Language.ES, "spa", "03f05a694412894ff930e9418fa05f52d66d6ad3", 114_264_182L to "a3ad93ea03eadd8f49910836ab08df84260a9ee819032c688e8cccf01a33e8b0", 497L to "8054192bfa6dd0fea97def00ced0826ad5043c727785c5546e93efcbd9b70579", "3be4549683e5c95ec1cab178638ab462e3da093a0e5419ff81316767dcb3c280"),
        V(Language.PT_BR, "por", "0b60fe3ec9126a6b6158afac517198d756e55b87", 114_262_646L to "fe819171c228aab12b74091ae7812e035e366fc70e0241683fe17c2638a94f4f", 480L to "802cc2e62fffe179deb3c302a6f90c1d62d9e9a4c7b9cb252a7071f4031b4247", "92d6f31e7cd6d96eed660cd750fc0dd7ad02c934c7d0ecaa5ceebce2f2abfeb6"),
    )

    val all: List<PackManifest> = voices.map { v ->
        fun url(path: String) = "https://huggingface.co/Xenova/mms-tts-${v.code}/resolve/${v.revision}/$path"
        PackManifest(
            id = idOf(v.language), kind = PackKind.Voice, version = "mms-tts-${v.code}@${v.revision.take(7)}",
            title = "Voz neural · ${v.language.displayNamePt}" + if (v.language == Language.EN_GB) " (sotaque não britânico; para britânico use a voz do sistema)" else "", languages = listOf(v.language.tag), engine = ENGINE,
            license = LICENSE, licenseNotice = LICENSE_NOTICE_PT,
            files = listOf(
                PackFile("onnx/model.onnx", v.model.first, v.model.second, url("onnx/model.onnx")),
                PackFile("vocab.json", v.vocab.first, v.vocab.second, url("vocab.json")),
                PackFile("config.json", CONFIG_SIZE, v.config, url("config.json")),
            ),
        )
    }

    fun idOf(language: Language) = "voz-mms-${language.tag.lowercase()}"
    fun forLanguage(language: Language): PackManifest? = all.firstOrNull { it.id == idOf(language) }
    override fun find(id: String): PackManifest? = all.firstOrNull { it.id == id }
}
