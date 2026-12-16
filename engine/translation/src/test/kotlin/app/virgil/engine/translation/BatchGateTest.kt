package app.virgil.engine.translation

import app.virgil.core.model.power.BatchDecision
import app.virgil.core.model.power.BatchSettings
import app.virgil.core.model.power.DeviceConditions
import app.virgil.core.model.power.PauseReason
import app.virgil.core.model.power.Thermal
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Test

/** O portão que liga as condições do aparelho à decisão: reage a mudanças sem sondar e respeita a espera para esfriar. */
class BatchGateTest {
    private class Source(initial: DeviceConditions) : ConditionSource {
        val cond = MutableStateFlow(initial)
        override fun current() = cond.value
        override val changes = cond.map { }
    }

    private fun gate(src: Source, settings: BatchSettings = BatchSettings(), active: Boolean = true, sheddable: Boolean = false, coolDown: Long = 100) =
        BatchGate(src, MutableStateFlow(settings), MutableStateFlow(active), sheddable, coolDownMs = coolDown)

    @Test fun `awaitWork libera na hora quando esta tudo bem`() = runBlocking {
        val g = gate(Source(DeviceConditions(batteryPercent = 80)))
        assertThat(withTimeout(2_000) { g.awaitWork() }).isEqualTo(BatchDecision.Run)
    }

    @Test fun `awaitWork espera esfriar e so libera depois da espera`() = runBlocking {
        val src = Source(DeviceConditions(thermalStatus = Thermal.CRITICAL, batteryPercent = 80))
        val g = gate(src, coolDown = 150)
        assertThat((g.evaluate() as BatchDecision.Pause).reason).isEqualTo(PauseReason.ThermalCritical)
        val t0 = System.currentTimeMillis()
        src.cond.value = src.cond.value.copy(thermalStatus = Thermal.NONE)
        withTimeout(3_000) { g.awaitWork() }
        assertThat(System.currentTimeMillis() - t0).isAtLeast(140)      // pelo menos a espera, sem consulta periódica do chamador
    }

    @Test fun `uma leitura que volta a esquentar reinicia a espera`() = runBlocking {
        val src = Source(DeviceConditions(thermalStatus = Thermal.CRITICAL, batteryPercent = 80))
        val g = gate(src, coolDown = 200)
        g.evaluate()
        src.cond.value = src.cond.value.copy(thermalStatus = Thermal.LIGHT); g.evaluate()
        src.cond.value = src.cond.value.copy(thermalStatus = Thermal.CRITICAL); g.evaluate()
        src.cond.value = src.cond.value.copy(thermalStatus = Thermal.LIGHT)
        assertThat(g.evaluate().canWork).isFalse()                       // voltar ao crítico zerou a espera
    }

    @Test fun `bateria, economia, carregador e segundo plano`() {
        val src = Source(DeviceConditions(batteryPercent = 10))
        val g = gate(src)
        assertThat((g.evaluate() as BatchDecision.Pause).reason).isEqualTo(PauseReason.LowBattery)
        src.cond.value = DeviceConditions(batteryPercent = 80, powerSave = true)
        assertThat((g.evaluate() as BatchDecision.Pause).reason).isEqualTo(PauseReason.PowerSave)
        src.cond.value = DeviceConditions(batteryPercent = 80)
        assertThat(g.evaluate().canWork).isTrue()
        assertThat(gate(src, active = false).evaluate()).isInstanceOf(BatchDecision.Pause::class.java)
        assertThat((gate(src, BatchSettings(onlyWhileCharging = true)).evaluate() as BatchDecision.Pause).reason).isEqualTo(PauseReason.WaitingForCharger)
    }

    @Test fun `aparelho morno nao segura nem a janela nem o lote`() {
        val src = Source(DeviceConditions(thermalStatus = Thermal.SEVERE, batteryPercent = 80))
        assertThat(gate(src, sheddable = true).evaluate()).isEqualTo(BatchDecision.Run)
        assertThat(gate(src, sheddable = false).evaluate()).isEqualTo(BatchDecision.Run)
    }

    @Test fun `mudanca de configuracao e de app ativo reavalia sem novo evento do aparelho`() = runBlocking {
        val src = Source(DeviceConditions(batteryPercent = 80))
        val settings = MutableStateFlow(BatchSettings(onlyWhileCharging = true))
        val g = BatchGate(src, settings, MutableStateFlow(true), sheddable = false, coolDownMs = 100)
        assertThat(withTimeout(2_000) { g.decisions.first() }).isInstanceOf(BatchDecision.Pause::class.java)
        settings.value = BatchSettings(onlyWhileCharging = false)
        assertThat(withTimeout(2_000) { g.awaitWork() }).isEqualTo(BatchDecision.Run)
    }
}
