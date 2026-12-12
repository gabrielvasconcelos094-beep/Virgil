package app.virgil.engine.audio

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.PlaybackParams
import app.virgil.engine.tts.AudioTimeline
import app.virgil.engine.tts.ChapterAudioGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File

data class PlaybackState(
    val audioId: Long? = null,
    val playing: Boolean = false,
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val speed: Float = 1f,
    /** Frase em reprodução no texto do capítulo (bloco e deslocamento), segundo a linha do tempo gravada. */
    val block: Int? = null,
    val offset: Int? = null,
    val error: String? = null,
    /** Tocando só um trecho do áudio (uma frase), e não o capítulo todo. */
    val segment: Boolean = false,
)

/**
 * Reproduz um áudio de capítulo já gerado, 100% offline. É independente da leitura em voz alta do sistema
 * (ver [app.virgil.engine.speech.SpeechEngine]): aqui toca um arquivo; lá o texto é falado ao vivo.
 * A reprodução acontece enquanto o app está ativo; não há serviço de mídia em segundo plano nesta versão.
 */
class ChapterAudioPlayer {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var player: MediaPlayer? = null
    private var ticker: Job? = null
    private var timeline: AudioTimeline? = null
    private var segmentEndMs: Long? = null
    private val _state = MutableStateFlow(PlaybackState())
    val state: StateFlow<PlaybackState> = _state.asStateFlow()

    /**
     * Toca [file] a partir de [startMs]. Com [endMs], toca só esse trecho (uma frase, localizada pela linha do tempo) e para sozinho.
     */
    fun play(audioId: Long, file: File, startMs: Long = 0, speed: Float = _state.value.speed, endMs: Long? = null) {
        release()
        segmentEndMs = endMs
        if (!file.isFile) { _state.value = PlaybackState(error = "O arquivo de áudio não está mais no aparelho."); return }
        timeline = ChapterAudioGenerator.readTimeline(file)
        val p = MediaPlayer()
        player = p
        runCatching {
            p.setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setUsage(AudioAttributes.USAGE_MEDIA).build())
            p.setDataSource(file.absolutePath)
            p.setOnCompletionListener { _state.value = _state.value.copy(playing = false, positionMs = _state.value.durationMs); ticker?.cancel() }
            p.setOnErrorListener { _, _, _ -> _state.value = PlaybackState(error = "Não foi possível reproduzir este áudio."); true }
            p.prepare()
            if (startMs > 0) p.seekTo(startMs.toInt())
            runCatching { p.playbackParams = PlaybackParams().setSpeed(speed) }
            p.start()
        }.onFailure { _state.value = PlaybackState(error = "Não foi possível reproduzir este áudio (${it.message})."); return }
        _state.value = PlaybackState(audioId = audioId, playing = true, positionMs = startMs, durationMs = p.duration.toLong(), speed = speed, segment = endMs != null)
        ticker = scope.launch { while (isActive) { tick(); delay(if (endMs != null) 50 else 250) } }
    }

    fun pause() { player?.let { if (it.isPlaying) it.pause() }; _state.value = _state.value.copy(playing = false) }
    fun resume() { player?.let { it.start(); _state.value = _state.value.copy(playing = true) } }
    fun toggle() { if (_state.value.playing) pause() else resume() }
    fun seekTo(ms: Long) { player?.seekTo(ms.toInt()); tick() }
    fun skip(deltaMs: Long) = seekTo((_state.value.positionMs + deltaMs).coerceIn(0, _state.value.durationMs))
    fun setSpeed(speed: Float) {
        val p = player ?: run { _state.value = _state.value.copy(speed = speed); return }
        runCatching { val was = p.isPlaying; p.playbackParams = PlaybackParams().setSpeed(speed); if (!was) p.pause() }
        _state.value = _state.value.copy(speed = speed)
    }

    private fun tick() {
        val p = player ?: return
        val pos = runCatching { p.currentPosition.toLong() }.getOrDefault(0L)
        val end = segmentEndMs
        if (end != null && pos >= end) { stop(); return }
        val cue = timeline?.cueAt(pos)
        _state.value = _state.value.copy(positionMs = pos, block = cue?.block, offset = cue?.start)
    }

    fun stop() { release(); segmentEndMs = null; _state.value = PlaybackState(speed = _state.value.speed) }

    private fun release() {
        ticker?.cancel(); ticker = null
        player?.let { runCatching { it.stop() }; it.release() }
        player = null
    }

    fun shutdown() { stop(); scope.coroutineContext[Job]?.cancel() }
}
