package app.virgil.engine.audio

/** Com que voz o áudio de um capítulo foi (ou será) gerado. */
enum class AudioEngine(val id: String, val labelPt: String, val hintPt: String) {
    System("system", "Voz do sistema", "O mecanismo de voz do Android. Sem download, sem custo; funciona nos seis idiomas."),
    Neural("mms", "Voz neural (IA)", "Modelo de voz que roda só neste aparelho. Precisa baixar a voz do idioma; não existe para italiano."),
    ;

    companion object {
        fun byId(id: String?) = entries.firstOrNull { it.id == id }
    }
}
