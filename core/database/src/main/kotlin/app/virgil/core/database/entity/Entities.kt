package app.virgil.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/*
 * Esquema local do Virgil. Princípios:
 *  - Arquivos de livros, capas e modelos ficam no armazenamento privado do app;
 *    o banco guarda apenas caminhos relativos e metadados (nada de BLOBs grandes).
 *  - Textos de capítulos NÃO ficam no banco: são extraídos para arquivos por capítulo,
 *    lidos sob demanda pelo leitor (evita cursores gigantes e limite de 2 MB por linha do CursorWindow).
 *  - Timestamps em epoch millis (UTC).
 */

@Entity(tableName = "books", indices = [Index("language"), Index("last_opened_at"), Index(value = ["content_hash"], unique = true)])
data class BookEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val author: String?,
    /** Tag BCP-47 do idioma detectado/declarado (ex.: "en-GB"). */
    val language: String?,
    /** Evidência da variante (ex.: "ortografia britânica: colour, centre"). */
    @ColumnInfo(name = "language_variant") val languageVariant: String?,
    val format: String,
    /** Diretório do livro relativo a filesDir/books. */
    @ColumnInfo(name = "storage_dir") val storageDir: String,
    @ColumnInfo(name = "cover_path") val coverPath: String?,
    @ColumnInfo(name = "content_hash") val contentHash: String,
    @ColumnInfo(name = "file_size") val fileSize: Long,
    val publisher: String?,
    val description: String?,
    @ColumnInfo(name = "published_date") val publishedDate: String?,
    @ColumnInfo(name = "chapter_count") val chapterCount: Int,
    @ColumnInfo(name = "total_chars") val totalChars: Long,
    @ColumnInfo(name = "added_at") val addedAt: Long,
    @ColumnInfo(name = "last_opened_at") val lastOpenedAt: Long?,
    @ColumnInfo(name = "finished_at") val finishedAt: Long?,
    /** Progresso global 0..1, desnormalizado para a estante. */
    val progress: Float = 0f,
    @ColumnInfo(name = "analysis_state") val analysisState: String = "Pending",
    /** Motivo da última falha da análise de dificuldade, prefixado com a versão do analisador ("v2: …"). */
    @ColumnInfo(name = "analysis_error") val analysisError: String? = null,
)

@Entity(
    tableName = "chapters",
    primaryKeys = ["book_id", "chapter_index"],
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
)
data class ChapterEntity(
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    val title: String?,
    /** Arquivo do texto estruturado do capítulo, relativo ao diretório do livro. */
    @ColumnInfo(name = "content_path") val contentPath: String,
    /** Deslocamento do início do capítulo no texto total — permite progresso global exato. */
    @ColumnInfo(name = "start_char") val startChar: Long,
    @ColumnInfo(name = "char_count") val charCount: Int,
    @ColumnInfo(name = "word_count") val wordCount: Int,
)

/** Entrada do sumário (TOC). Pode apontar para o meio de um capítulo e ter hierarquia. */
@Entity(
    tableName = "toc_entries",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("book_id")],
)
data class TocEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "book_id") val bookId: Long,
    val ordinal: Int,
    val depth: Int,
    val title: String,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    @ColumnInfo(name = "char_offset") val charOffset: Int,
)

@Entity(
    tableName = "reading_positions",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
)
data class ReadingPositionEntity(
    @PrimaryKey @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    @ColumnInfo(name = "char_offset") val charOffset: Int,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

@Entity(
    tableName = "bookmarks",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("book_id")],
)
data class BookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    @ColumnInfo(name = "char_offset") val charOffset: Int,
    /** Trecho curto para identificar o marcador na lista. */
    val excerpt: String,
    val note: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * Passagem destacada pelo leitor, com nota opcional. Os offsets são do texto do capítulo (o mesmo sistema dos marcadores e da
 * posição de leitura); [text] guarda a passagem como estava, para a lista e a exportação não dependerem do arquivo do livro.
 */
@Entity(
    tableName = "highlights",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["book_id", "chapter_index"]), Index("created_at")],
)
data class HighlightEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    @ColumnInfo(name = "start_offset") val startOffset: Int,
    /** Exclusivo. */
    @ColumnInfo(name = "end_offset") val endOffset: Int,
    val text: String,
    val note: String?,
    /** Nome de HighlightColor. */
    val color: String,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/**
 * Vocabulário pessoal: palavras e expressões (kind = Word | Expression).
 * Unicidade por (idioma, termo normalizado): consultas repetidas incrementam lookup_count.
 */
@Entity(
    tableName = "vocabulary",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index(value = ["language", "term_key"], unique = true), Index("book_id"), Index("state"), Index("created_at")],
)
data class VocabularyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val term: String,
    /** Forma normalizada (minúsculas, sem pontuação nas bordas) usada para unicidade e busca. */
    @ColumnInfo(name = "term_key") val termKey: String,
    val lemma: String?,
    val language: String,
    val kind: String,
    val translation: String,
    @ColumnInfo(name = "context_sentence") val contextSentence: String?,
    @ColumnInfo(name = "context_translation") val contextTranslation: String?,
    @ColumnInfo(name = "book_id") val bookId: Long?,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int?,
    @ColumnInfo(name = "char_offset") val charOffset: Int?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "lookup_count") val lookupCount: Int = 1,
    val state: String = "New",
    val note: String?,
    /** true quando adicionada manualmente pelo usuário (não por consulta no leitor). */
    val manual: Boolean = false,
    /** O que o leitor não sabe desta palavra: "Meaning" (significado), "Pronunciation" (pronúncia) ou "Both" (ambos). Marca ativa enquanto o estado não for Known/Ignored. */
    @ColumnInfo(name = "mark_kind", defaultValue = "Meaning") val markKind: String = "Meaning",
    /**
     * Como a entrada nasceu: "Tap" (consulta ou inclusão do usuário) ou "Reading" (palavra que o leitor passou sem consultar,
     * guardada como conhecida). As telas de vocabulário e os números de revisão só consideram "Tap"; tocar numa palavra
     * "Reading" a devolve para "Tap" como palavra nova.
     */
    @ColumnInfo(name = "origin", defaultValue = "'Tap'") val origin: String = "Tap",
)

/** Histórico de consultas no leitor (inclui frases e parágrafos, que não entram no vocabulário). */
@Entity(
    tableName = "lookup_history",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.SET_NULL)],
    indices = [Index("book_id"), Index("created_at")],
)
data class LookupHistoryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "book_id") val bookId: Long?,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int?,
    val language: String,
    val kind: String,
    @ColumnInfo(name = "source_text") val sourceText: String,
    val result: String?,
    @ColumnInfo(name = "from_cache") val fromCache: Boolean,
    @ColumnInfo(name = "latency_ms") val latencyMs: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * Cache de traduções. Chave = hash(modelo, operação, idioma, texto normalizado, contexto).
 * O id do modelo entra na chave: trocar de modelo não reaproveita resultados de outro.
 */
@Entity(tableName = "translation_cache", indices = [Index("last_used_at"), Index("book_id")])
data class TranslationCacheEntity(
    @PrimaryKey @ColumnInfo(name = "cache_key") val cacheKey: String,
    @ColumnInfo(name = "model_id") val modelId: String,
    val kind: String,
    val language: String,
    @ColumnInfo(name = "source_text") val sourceText: String,
    val result: String,
    /** Resultado secundário (ex.: tradução da frase obtida junto com a da palavra). */
    @ColumnInfo(name = "secondary_result") val secondaryResult: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "last_used_at") val lastUsedAt: Long,
    @ColumnInfo(name = "hit_count") val hitCount: Int = 0,
    /** Livro de onde veio o pedido (para apagar junto com o livro e para o "fixado"). */
    @ColumnInfo(name = "book_id", defaultValue = "NULL") val bookId: Long? = null,
    /** Traduzido por um pedido explícito de capítulo: não sai do cache pela limpeza por uso, só ao apagar o livro ou pelas configurações. */
    @ColumnInfo(name = "pinned", defaultValue = "0") val pinned: Boolean = false,
)

/** Estado de agendamento (FSRS) de uma entrada de vocabulário. */
@Entity(
    tableName = "review_cards",
    foreignKeys = [ForeignKey(entity = VocabularyEntity::class, parentColumns = ["id"], childColumns = ["vocabulary_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("due_at")],
)
data class ReviewCardEntity(
    @PrimaryKey @ColumnInfo(name = "vocabulary_id") val vocabularyId: Long,
    val stability: Double,
    val difficulty: Double,
    @ColumnInfo(name = "due_at") val dueAt: Long,
    @ColumnInfo(name = "last_review_at") val lastReviewAt: Long?,
    val reps: Int,
    val lapses: Int,
    /** New | Learning | Review | Relearning */
    val phase: String,
)

@Entity(
    tableName = "review_logs",
    foreignKeys = [ForeignKey(entity = VocabularyEntity::class, parentColumns = ["id"], childColumns = ["vocabulary_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("vocabulary_id"), Index("reviewed_at")],
)
data class ReviewLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "vocabulary_id") val vocabularyId: Long,
    /** 1 Esqueci · 2 Difícil · 3 Bom · 4 Fácil */
    val rating: Int,
    @ColumnInfo(name = "reviewed_at") val reviewedAt: Long,
    @ColumnInfo(name = "elapsed_days") val elapsedDays: Double,
    @ColumnInfo(name = "scheduled_days") val scheduledDays: Double,
    @ColumnInfo(name = "stability_after") val stabilityAfter: Double,
    @ColumnInfo(name = "difficulty_after") val difficultyAfter: Double,
    @ColumnInfo(name = "duration_ms") val durationMs: Long?,
)

/** Sessões de leitura: base das estatísticas de tempo e ritmo. */
@Entity(
    tableName = "reading_sessions",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("book_id"), Index("started_at")],
)
data class ReadingSessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "started_at") val startedAt: Long,
    @ColumnInfo(name = "ended_at") val endedAt: Long,
    /** Tempo efetivo (pausas longas e app em segundo plano descontados). */
    @ColumnInfo(name = "active_ms") val activeMs: Long,
    @ColumnInfo(name = "chars_advanced") val charsAdvanced: Long,
    val lookups: Int,
    /**
     * [charsAdvanced] conta só o que foi lido em sequência. Até a 1.4 o total incluía a posição em que o livro foi aberto e os
     * saltos pelo sumário; essas sessões ficam com false e não entram no cálculo do ritmo de leitura.
     */
    @ColumnInfo(name = "pace_measured", defaultValue = "0") val paceMeasured: Boolean = false,
)

@Entity(tableName = "installed_models")
data class InstalledModelEntity(
    @PrimaryKey @ColumnInfo(name = "model_id") val modelId: String,
    @ColumnInfo(name = "file_name") val fileName: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    val sha256: String,
    /** Downloading | Verifying | Ready | Corrupt */
    val status: String,
    @ColumnInfo(name = "downloaded_bytes") val downloadedBytes: Long,
    @ColumnInfo(name = "installed_at") val installedAt: Long?,
    @ColumnInfo(name = "last_used_at") val lastUsedAt: Long?,
)

/** Nível declarado pelo usuário em cada idioma (autoavaliação, não certificação). */
@Entity(tableName = "language_profiles")
data class LanguageProfileEntity(
    @PrimaryKey val language: String,
    val level: String,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
)

/** Resultado da análise de dificuldade do livro inteiro. */
@Entity(
    tableName = "difficulty_analyses",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
)
data class DifficultyAnalysisEntity(
    @PrimaryKey @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "level_low") val levelLow: String,
    @ColumnInfo(name = "level_high") val levelHigh: String,
    val confidence: Float,
    /** Métricas brutas serializadas em JSON (vocabulário, sintaxe, gramática, estilo). */
    @ColumnInfo(name = "metrics_json") val metricsJson: String,
    /** Observações em português geradas a partir das métricas (determinísticas). */
    @ColumnInfo(name = "findings_json") val findingsJson: String,
    @ColumnInfo(name = "analyzer_version") val analyzerVersion: Int,
    @ColumnInfo(name = "analyzed_at") val analyzedAt: Long,
)

@Entity(
    tableName = "chapter_difficulty",
    primaryKeys = ["book_id", "chapter_index"],
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
)
data class ChapterDifficultyEntity(
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    @ColumnInfo(name = "level_low") val levelLow: String,
    @ColumnInfo(name = "level_high") val levelHigh: String,
    val score: Float,
    @ColumnInfo(name = "metrics_json") val metricsJson: String,
)

/**
 * Áudio de capítulo gerado no aparelho. Um por capítulo e por motor ("system" = voz do sistema, "mms" = voz neural).
 * O arquivo fica em files/audio/[filePath]; apagar a linha e o arquivo nunca toca no texto do capítulo.
 */
@Entity(
    tableName = "chapter_audio",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["book_id", "chapter_index", "engine"], unique = true)],
)
data class ChapterAudioEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    val engine: String,
    /** Voz usada: nome da voz do sistema ou id do pacote de voz neural. */
    @ColumnInfo(name = "voice_id") val voiceId: String,
    val language: String,
    /** Relativo a filesDir/audio. */
    @ColumnInfo(name = "file_path") val filePath: String,
    @ColumnInfo(name = "size_bytes") val sizeBytes: Long,
    @ColumnInfo(name = "duration_ms") val durationMs: Long,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

/**
 * Pedido de tradução de um capítulo ("Traduzir este capítulo agora"). Guarda só o estado da tarefa e medições técnicas;
 * quais itens já estão prontos vem do cache de traduções (fonte única da verdade), então apagar traduções ou trocar de modelo
 * não deixa "concluído" falso. Nenhum texto do livro é guardado aqui.
 */
@Entity(
    tableName = "pretranslation_jobs",
    foreignKeys = [ForeignKey(entity = BookEntity::class, parentColumns = ["id"], childColumns = ["book_id"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["book_id", "chapter_index"], unique = true)],
)
data class PretranslationJobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(name = "book_id") val bookId: Long,
    @ColumnInfo(name = "chapter_index") val chapterIndex: Int,
    val language: String,
    /** Bloco (parágrafo) do capítulo de onde o pedido começou. */
    @ColumnInfo(name = "from_block") val fromBlock: Int,
    /** Último bloco do pedido (inclusive); nulo = até o fim do capítulo. */
    @ColumnInfo(name = "to_block") val toBlock: Int? = null,
    /** "Running" | "Paused" | "Finished" | "Cancelled". */
    val state: String,
    /** Motivo da pausa (nome de PauseReason) quando [state] é "Paused". */
    @ColumnInfo(name = "pause_reason") val pauseReason: String? = null,
    /** O leitor pediu para pausar: só ele retoma. */
    @ColumnInfo(name = "manual_pause") val manualPause: Boolean = false,
    @ColumnInfo(name = "total_items") val totalItems: Int = 0,
    @ColumnInfo(name = "done_items") val doneItems: Int = 0,
    @ColumnInfo(name = "error_items") val errorItems: Int = 0,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "finished_at") val finishedAt: Long? = null,
    // ---- medições locais desta tarefa (sem texto, sem dados pessoais)
    /** Tempo de inferência somado, em ms (só dos itens que rodaram o modelo). */
    @ColumnInfo(name = "inference_ms") val inferenceMs: Long = 0,
    @ColumnInfo(name = "inferred_items") val inferredItems: Int = 0,
    @ColumnInfo(name = "thermal_pauses") val thermalPauses: Int = 0,
    @ColumnInfo(name = "battery_pauses") val batteryPauses: Int = 0,
    /** Maior estado térmico visto (PowerManager.THERMAL_STATUS_*; 0 quando o sistema não informa). */
    @ColumnInfo(name = "peak_thermal") val peakThermal: Int = 0,
    /** Percentual de bateria no início e no fim da última execução; -1 = sem leitura. */
    @ColumnInfo(name = "battery_start") val batteryStart: Int = -1,
    @ColumnInfo(name = "battery_end") val batteryEnd: Int = -1,
    /** Maior RSS do processo visto durante a tarefa (VmHWM), em KB; 0 = sem leitura. */
    @ColumnInfo(name = "peak_rss_kb") val peakRssKb: Long = 0,
)

/** Um parágrafo (bloco) do capítulo em que algum item falhou; a tarefa seguiu adiante. Apagado ao retomar, para tentar de novo. */
@Entity(
    tableName = "pretranslation_errors",
    primaryKeys = ["job_id", "block_index"],
    foreignKeys = [ForeignKey(entity = PretranslationJobEntity::class, parentColumns = ["id"], childColumns = ["job_id"], onDelete = ForeignKey.CASCADE)],
)
data class PretranslationErrorEntity(
    @ColumnInfo(name = "job_id") val jobId: Long,
    @ColumnInfo(name = "block_index") val blockIndex: Int,
    val message: String,
)
