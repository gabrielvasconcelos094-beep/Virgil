package app.virgil.core.model.power

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class BatchPolicyTest {
    private val s = BatchSettings()
    private fun cond(t: Int = Thermal.NONE, pct: Int = 80, charging: Boolean = false, save: Boolean = false, overheat: Boolean = false) =
        DeviceConditions(thermalStatus = t, batteryPercent = pct, charging = charging, powerSave = save, batteryOverheat = overheat)

    private fun gov(shed: Boolean = false) = BatchGovernor(shed, coolDownMs = 100_000)

    @Test fun condicoesNormaisPermitem() {
        assertThat(gov().decide(cond(), s, 0, true)).isEqualTo(BatchDecision.Run)
        assertThat(gov().decide(cond(Thermal.LIGHT), s, 0, true)).isEqualTo(BatchDecision.Run)
    }

    @Test fun aparelhoMornoNaoFreiaNemPausa() {
        for (t in listOf(Thermal.LIGHT, Thermal.MODERATE, Thermal.SEVERE)) {
            assertThat(gov().decide(cond(t), s, 0, true)).isEqualTo(BatchDecision.Run)
            assertThat(gov().decide(cond(t, charging = true), s, 0, true)).isEqualTo(BatchDecision.Run)
            assertThat(gov(shed = true).decide(cond(t), s, 0, true)).isEqualTo(BatchDecision.Run)   // a tradução à frente também segue
        }
    }

    @Test fun soOEstadoCriticoDoAndroidPausa() {
        for (t in listOf(Thermal.CRITICAL, Thermal.EMERGENCY, Thermal.SHUTDOWN)) {
            val d = gov().decide(cond(t), s, 0, true) as BatchDecision.Pause
            assertThat(d.reason).isEqualTo(PauseReason.ThermalCritical)
            assertThat(d.stopNow).isTrue()
        }
    }

    @Test fun retomadaDepoisDeSairDoCriticoPorTempoSeguido() {
        val g = gov()
        g.decide(cond(Thermal.CRITICAL), s, 0, true)
        // saiu do crítico (ainda "severo"): começa a contar, ainda pausado e com a hora prevista
        val a = g.decide(cond(Thermal.SEVERE), s, 10_000, true) as BatchDecision.Pause
        assertThat(a.retryAtMs).isEqualTo(110_000)
        // voltou ao crítico no meio da espera: a contagem zera
        assertThat(g.decide(cond(Thermal.CRITICAL), s, 50_000, true)).isInstanceOf(BatchDecision.Pause::class.java)
        assertThat((g.decide(cond(Thermal.MODERATE), s, 60_000, true) as BatchDecision.Pause).retryAtMs).isEqualTo(160_000)
        assertThat(g.decide(cond(Thermal.MODERATE), s, 159_999, true)).isInstanceOf(BatchDecision.Pause::class.java)
        assertThat(g.decide(cond(Thermal.MODERATE), s, 160_000, true)).isEqualTo(BatchDecision.Run)
    }

    @Test fun bateriaBaixaForaDaTomadaPausaComHisterese() {
        val g = gov()
        assertThat((g.decide(cond(pct = 19), s, 0, true) as BatchDecision.Pause).reason).isEqualTo(PauseReason.LowBattery)
        assertThat(g.decide(cond(pct = 21), s, 1, true)).isInstanceOf(BatchDecision.Pause::class.java)   // ainda dentro da margem
        assertThat(g.decide(cond(pct = 23), s, 2, true)).isEqualTo(BatchDecision.Run)
        assertThat(gov().decide(cond(pct = 5, charging = true), s, 0, true)).isEqualTo(BatchDecision.Run)
        assertThat(gov().decide(cond(pct = -1), s, 0, true)).isEqualTo(BatchDecision.Run)     // sem leitura não bloqueia
    }

    @Test fun limiteDaBateriaEConfiguravel() {
        val custom = BatchSettings(minBatteryPercent = 50)
        assertThat(gov().decide(cond(pct = 45), custom, 0, true)).isInstanceOf(BatchDecision.Pause::class.java)
        assertThat(gov().decide(cond(pct = 45), BatchSettings(minBatteryPercent = 30), 0, true)).isEqualTo(BatchDecision.Run)
    }

    @Test fun economiaDeEnergiaPausaForaDaTomada() {
        assertThat((gov().decide(cond(save = true), s, 0, true) as BatchDecision.Pause).reason).isEqualTo(PauseReason.PowerSave)
        assertThat(gov().decide(cond(save = true, charging = true), s, 0, true)).isEqualTo(BatchDecision.Run)
    }

    @Test fun soCarregandoEsperaOCarregadorNoLoteENaJanela() {
        val only = BatchSettings(onlyWhileCharging = true)
        assertThat((gov().decide(cond(), only, 0, true) as BatchDecision.Pause).reason).isEqualTo(PauseReason.WaitingForCharger)
        assertThat(gov().decide(cond(charging = true), only, 0, true)).isEqualTo(BatchDecision.Run)
        assertThat((gov(shed = true).decide(cond(), only, 0, true) as BatchDecision.Pause).reason).isEqualTo(PauseReason.WaitingForCharger)   // a janela é o maior consumo contínuo: também espera
    }

    @Test fun appEmSegundoPlanoPausa() {
        assertThat((gov().decide(cond(), s, 0, false) as BatchDecision.Pause).reason).isEqualTo(PauseReason.AppInBackground)
    }

    @Test fun androidNove_semApiTermica_usaSoOSinalDeSuperaquecimentoDaBateria() {
        val a9 = DeviceConditions(thermalStatus = Thermal.NONE, thermalApi = false, batteryOverheat = true, batteryPercent = 80)
        assertThat(gov().decide(a9, s, 0, true)).isInstanceOf(BatchDecision.Pause::class.java)
        assertThat(gov().decide(a9.copy(batteryOverheat = false), s, 0, true)).isEqualTo(BatchDecision.Run)
    }

    @Test fun calorCriticoTemPrioridadeSobreOutrosMotivos() {
        val d = gov().decide(cond(Thermal.CRITICAL, pct = 5, save = true), BatchSettings(onlyWhileCharging = true), 0, false) as BatchDecision.Pause
        assertThat(d.reason).isEqualTo(PauseReason.ThermalCritical)
    }
}
