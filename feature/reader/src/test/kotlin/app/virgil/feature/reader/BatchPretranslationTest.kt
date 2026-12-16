package app.virgil.feature.reader

import app.virgil.core.model.Language
import app.virgil.core.model.power.BatchSettings
import app.virgil.core.model.power.PauseReason
import app.virgil.core.model.power.Thermal
import app.virgil.engine.books.model.Block
import app.virgil.engine.books.model.BlockType
import app.virgil.engine.books.model.ChapterDoc
import app.virgil.engine.translation.EngineStatus
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Test

/** Gestão térmica, de bateria e de pausa da tradução em lote, contra aparelho e motor falsos (nenhuma medição real). */
class BatchPretranslationTest {
    private val doc = ChapterDoc(
        0, "T", listOf(
            Block(BlockType.Paragraph, 0, "They talked for a while. It was late."),
            Block(BlockType.Paragraph, 40, "Nobody came tonight."),
            Block(BlockType.Paragraph, 70, "Silence followed everything."),
        ),
    )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @After fun tearDown() = scope.cancel()

    private fun runner(t: FakeTranslator, env: Env, tapBackoff: Long = 50) =
        ChapterPretranslator(t, scope, batchGate = env.batch, followGate = env.follow, tapBackoffMs = tapBackoff, peakRssKb = { 123 })

    // 3 — vários blocos em sequência, um item por vez
    @Test fun variosBlocosEmSequenciaSemSimultaneidade() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.finished }
        val st = p.state.value
        assertThat(st.blocks).containsExactly(BlockState.Done, BlockState.Done, BlockState.Done)
        assertThat(st.done).isEqualTo(st.total)
        assertThat(t.maxConcurrent).isEqualTo(1)                                // 15 — nunca dois ao mesmo tempo
        assertThat(t.started.map { it.blockIndexHint(doc) }).isInOrder()        // parágrafos na ordem
        assertThat(st.stats!!.inferredItems).isEqualTo(t.inferences.get())      // medição bate com a contagem independente
        assertThat(st.stats!!.peakRssKb).isEqualTo(123)
        assertThat(st.message()).isEqualTo("Tradução concluída.")
    }

    // 4 + 14 — pausa manual no meio de um item, retomada do mesmo item, sem duplicar
    @Test fun pausaManualInterrompeORetomaDoMesmoItemSemDuplicar() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.slow = setOf("Nobody came tonight.")
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { t.started.any { it.text == "Nobody came tonight." } }
        p.pause()
        waitFor { p.state.value.phase == JobPhase.Paused }
        assertThat(p.state.value.pause).isEqualTo(PauseReason.Manual)
        assertThat(t.cancels.get()).isGreaterThan(0)
        val before = t.started.size
        Thread.sleep(300)
        assertThat(t.started.size).isEqualTo(before)                            // parado: sem trabalho nenhum
        assertThat(p.state.value.blocks[1]).isNotEqualTo(BlockState.Done)       // bloco incompleto nunca vira concluído
        t.slow = emptySet(); p.resume()
        waitFor { p.state.value.finished }
        // cada item rodou o modelo uma vez só: o interrompido não foi gravado e foi refeito do zero
        assertThat(t.inferences.get()).isEqualTo(p.state.value.total)
        assertThat(t.cache).hasSize(p.state.value.total)
    }

    // 10 + 11 — aquecimento: pausa, não consulta enquanto quente, retoma só depois de esfriar
    @Test fun aquecimentoPausaERetomaDepoisDeEsfriar() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.slow = setOf("Nobody came tonight.")
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { t.started.any { it.text == "Nobody came tonight." } }
        env.device.set { it.copy(thermalStatus = Thermal.SEVERE) }
        waitFor { p.state.value.pause == PauseReason.Thermal }
        assertThat(p.state.value.message()).isEqualTo("Processamento pausado para reduzir o aquecimento do dispositivo.")
        assertThat(t.cancels.get()).isGreaterThan(0)
        val before = t.started.size
        Thread.sleep(300)
        assertThat(t.started.size).isEqualTo(before)
        t.slow = emptySet()
        env.device.set { it.copy(thermalStatus = Thermal.LIGHT) }               // esfriou, mas ainda dentro da espera
        Thread.sleep(40)
        assertThat(p.state.value.phase).isEqualTo(JobPhase.Paused)
        waitFor { p.state.value.finished }                                       // depois da espera, sozinho
        assertThat(p.state.value.stats!!.thermalPauses).isEqualTo(1)
        assertThat(p.state.value.stats!!.peakThermal).isEqualTo(Thermal.SEVERE)   // o pico que causou a pausa consta, mesmo sem nenhum item ter terminado
        assertThat(t.inferences.get()).isEqualTo(p.state.value.total)
    }

    @Test fun estadoCriticoDiferenciaAMensagem() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.slow = setOf("Nobody came tonight.")
        env.device.set { it.copy(thermalStatus = Thermal.CRITICAL) }
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.pause == PauseReason.ThermalCritical }
        assertThat(p.state.value.message()).isEqualTo("Seu dispositivo está aquecido. A tradução será retomada quando as condições forem adequadas.")
        assertThat(t.started).isEmpty()                                           // nem começou
    }

    // moderado, sem carregar: segue em ritmo reduzido, sem parar
    @Test fun moderadoSemCarregarSegueEmRitmoReduzido() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        env.device.set { it.copy(thermalStatus = Thermal.MODERATE) }
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.throttled || p.state.value.finished }
        waitFor { p.state.value.finished }
        assertThat(p.state.value.stats!!.thermalPauses).isEqualTo(0)
    }

    // 7 — bateria abaixo do limite
    @Test fun bateriaBaixaPausaERetomaAoCarregarOuRecuperar() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        env.device.set { it.copy(batteryPercent = 12) }
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.pause == PauseReason.LowBattery }
        assertThat(p.state.value.message()).isEqualTo("Aguardando bateria suficiente para continuar.")
        assertThat(t.started).isEmpty()
        // 8 — carregador conectado libera
        env.device.set { it.copy(charging = true) }
        waitFor { p.state.value.finished }
        assertThat(p.state.value.stats!!.batteryPauses).isEqualTo(1)
    }

    // 9 — economia de bateria
    @Test fun economiaDeBateriaPausa() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        env.device.set { it.copy(powerSave = true) }
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.pause == PauseReason.PowerSave }
        assertThat(t.started).isEmpty()
        env.device.set { it.copy(powerSave = false) }
        waitFor { p.state.value.finished }
    }

    // "só com o carregador": espera, e ligar o carregador libera
    @Test fun soComCarregadorAguardaOCarregador() {
        val t = FakeTranslator(); val env = Env(settings = kotlinx.coroutines.flow.MutableStateFlow(BatchSettings(onlyWhileCharging = true))); val p = runner(t, env)
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.pause == PauseReason.WaitingForCharger }
        assertThat(t.started).isEmpty()
        env.device.set { it.copy(charging = true) }
        waitFor { p.state.value.finished }
    }

    @Test fun appEmSegundoPlanoPausaEVoltaAoVoltar() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        env.appActive.value = false
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.pause == PauseReason.AppInBackground }
        assertThat(t.started).isEmpty()
        env.appActive.value = true
        waitFor { p.state.value.finished }
    }

    // 2 — um toque interrompe o item do lote; o lote espera e refaz o item, sem duplicar
    @Test fun toqueInterrompeOItemEOLoteVoltaDepoisSemDuplicar() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.slow = setOf("Nobody came tonight.")
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { t.started.any { it.text == "Nobody came tonight." } }
        val startedBefore = t.started.size
        t.cancelBackground()                                // o que o motor faz quando o leitor toca
        t.slow = emptySet()
        waitFor { p.state.value.finished }
        assertThat(t.inferences.get()).isEqualTo(p.state.value.total)
        assertThat(t.started.count { it.text == "Nobody came tonight." }).isEqualTo(2)   // tentou, foi interrompido, refez
        assertThat(t.started.size).isGreaterThan(startedBefore)               // o item interrompido foi pedido de novo
    }

    // 12 — modelo ausente / não carrega
    @Test fun semModeloNaoComecaEAvisa() {
        val t = FakeTranslator(); t.status.value = EngineStatus.NoModel
        val p = runner(t, Env())
        p.start(1, 0, Language.EN_GB, doc)
        assertThat(p.state.value.running).isFalse()
        assertThat(p.state.value.error).contains("modelo")
        assertThat(t.started).isEmpty()
    }

    @Test fun modeloQueNaoCarregaPausaSemTentarEmLoopERetomaComRetomar() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.failEverything = "não carregou"
        t.status.value = EngineStatus.Failed(app.virgil.engine.translation.ModelCatalog.TranslateGemma4B, "não carregou")
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.pause == PauseReason.ModelUnavailable }
        val tries = t.started.size
        Thread.sleep(300)
        assertThat(t.started.size).isEqualTo(tries)                              // sem laço de tentativas
        assertThat(p.state.value.blocks.none { it == BlockState.Done }).isTrue()
        t.failEverything = null; t.status.value = EngineStatus.Idle(app.virgil.engine.translation.ModelCatalog.TranslateGemma4B)
        p.resume()
        waitFor { p.state.value.finished }
    }

    // 13 — um trecho que falha não derruba o capítulo
    @Test fun falhaDeUmItemNaoAbortaAsDemais() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.failText = "Nobody came tonight."
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.finished }
        val st = p.state.value
        assertThat(st.blocks[0]).isEqualTo(BlockState.Done)
        assertThat(st.blocks[1]).isEqualTo(BlockState.Error)
        assertThat(st.blocks[2]).isEqualTo(BlockState.Done)
        assertThat(st.errorItems).isEqualTo(1)
        assertThat(st.message()).contains("1 trechos")
    }

    // cancelar guarda o que foi feito e para
    @Test fun cancelarParaEMantemOCache() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.slow = setOf("Nobody came tonight.")
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { t.started.any { it.text == "Nobody came tonight." } }
        p.cancel()
        assertThat(p.state.value.phase).isEqualTo(JobPhase.Cancelled)
        val kept = t.cache.size
        Thread.sleep(200)
        assertThat(t.cache.size).isEqualTo(kept)
        assertThat(kept).isGreaterThan(0)
    }

    // continuar depois de cancelar: pula o que o cache já tem
    @Test fun continuarDepoisDeCancelarNaoRefazOQueEstaPronto() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.slow = setOf("Nobody came tonight.")
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { t.started.any { it.text == "Nobody came tonight." } }
        p.cancel()
        val ran = t.inferences.get()
        t.slow = emptySet()
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.finished }
        assertThat(t.inferences.get()).isEqualTo(p.state.value.total)           // total de inferências = itens, nenhum repetido
        assertThat(ran).isLessThan(p.state.value.total)
    }

    // 1 + 16 — a tradução imediata de uma palavra não passa pelo lote nem pela política
    @Test fun traducaoImediataNaoPassaPeloLote() {
        val t = FakeTranslator(); val env = Env()
        env.device.set { it.copy(thermalStatus = Thermal.CRITICAL, batteryPercent = 3, powerSave = true) }
        runner(t, env)                                                            // nenhum lote iniciado
        val r = app.virgil.engine.translation.TranslationRequest(app.virgil.core.model.SelectionKind.Word, Language.EN_GB, "talked", "They talked.", 1L, 0)
        val ev = kotlinx.coroutines.runBlocking { t.translate(r).let { f -> var last: app.virgil.engine.translation.TranslationEvent? = null; f.collect { last = it }; last } }
        assertThat(ev).isInstanceOf(app.virgil.engine.translation.TranslationEvent.Done::class.java)
        assertThat(env.batch.evaluate().canWork).isFalse()                        // o lote estaria parado; o toque não é afetado
    }

    // janela de leitura é a primeira a ceder
    @Test fun janelaDeLeituraParaEmModeradoMasOLoteNao() {
        val t = FakeTranslator(); val env = Env()
        env.device.set { it.copy(thermalStatus = Thermal.MODERATE) }
        val p = runner(t, env)
        p.follow(1, 0, Language.EN_GB, doc, block = 0, paused = false)
        Thread.sleep(200)
        assertThat(t.started).isEmpty()                                           // janela nem começou
        assertThat(env.batch.evaluate().canWork).isTrue()                         // lote segue (reduzido)
    }

    @Test fun janelaEmAndamentoCedeQuandoOAparelhoEsquenta() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        t.slow = setOf("Nobody came tonight.")
        p.follow(1, 0, Language.EN_GB, doc, block = 0, paused = false, ahead = 2)
        waitFor { t.started.any { it.text == "Nobody came tonight." } }
        env.device.set { it.copy(thermalStatus = Thermal.MODERATE) }
        waitFor { t.cancels.get() > 0 }
        val n = t.started.size
        Thread.sleep(300)
        assertThat(t.started.size).isEqualTo(n)
    }

    @Test fun soCarregandoTambemSeguraATraducaoAFrente() {
        val t = FakeTranslator()
        val env = Env(settings = kotlinx.coroutines.flow.MutableStateFlow(BatchSettings(onlyWhileCharging = true)))
        val p = runner(t, env)
        p.follow(1, 0, Language.EN_GB, doc, block = 0, paused = false)
        Thread.sleep(200)
        assertThat(t.started).isEmpty()
    }

    // 15 — janela cede quando o capítulo todo é pedido
    @Test fun capituloInteiroSubstituiAJanela() {
        val t = FakeTranslator(); val env = Env(); val p = runner(t, env)
        p.follow(1, 0, Language.EN_GB, doc, block = 0, paused = false, ahead = 0)
        p.start(1, 0, Language.EN_GB, doc)
        waitFor { p.state.value.finished }
        assertThat(t.maxConcurrent).isEqualTo(1)
        assertThat(t.inferences.get()).isEqualTo(p.state.value.total)
    }

    private fun app.virgil.engine.translation.TranslationRequest.blockIndexHint(d: ChapterDoc): Int {
        val needle = context ?: text
        return d.blocks.indexOfFirst { it.text.contains(needle) }
    }
}
