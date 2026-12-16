package app.virgil.core.model.power

/** Valores de `PowerManager.THERMAL_STATUS_*` (Android 10+). Mantidos aqui para a regra poder ser testada fora do Android. */
object Thermal {
    const val NONE = 0
    const val LIGHT = 1
    const val MODERATE = 2
    const val SEVERE = 3
    const val CRITICAL = 4
    const val EMERGENCY = 5
    const val SHUTDOWN = 6
}

/** Retrato das condições do aparelho num instante. */
data class DeviceConditions(
    /** `PowerManager.currentThermalStatus` (API 29+); [Thermal.NONE] quando o sistema não informa. */
    val thermalStatus: Int = Thermal.NONE,
    /** Verdadeiro quando o sistema informa a API térmica (Android 10+). No Android 9 só existe [batteryOverheat]. */
    val thermalApi: Boolean = true,
    /** `BatteryManager.BATTERY_HEALTH_OVERHEAT`: sinal oficial de superaquecimento da bateria, definido pelo fabricante (todas as versões). */
    val batteryOverheat: Boolean = false,
    /** -1 = desconhecido. */
    val batteryPercent: Int = -1,
    val charging: Boolean = false,
    val powerSave: Boolean = false,
    /** Temperatura da bateria em décimos de °C, só para registro (nenhuma decisão usa este número). */
    val batteryTempTenthsC: Int? = null,
) {
    /** O pior entre o estado térmico do sistema e o sinal de superaquecimento da bateria. */
    val effectiveThermal: Int get() = maxOf(thermalStatus, if (batteryOverheat) Thermal.SEVERE else Thermal.NONE)
}

/** O que o leitor escolheu para tarefas grandes de IA (capítulo pedido e tradução à frente). */
data class BatchSettings(
    val onlyWhileCharging: Boolean = false,
    /** Abaixo disto, fora da tomada, o trabalho espera. */
    val minBatteryPercent: Int = DEFAULT_MIN_BATTERY,
) {
    companion object {
        const val DEFAULT_MIN_BATTERY = 20
        val MIN_BATTERY_CHOICES = listOf(10, 20, 30, 50)
    }
}

enum class PauseReason {
    /** Aparelho aquecido (a partir do estado "severo", ou "moderado" para a janela de leitura e na tomada). */
    Thermal,
    /** Estado "crítico" ou pior. */
    ThermalCritical,
    LowBattery,
    PowerSave,
    WaitingForCharger,
    AppInBackground,
    /** O leitor pausou. */
    Manual,
    /** Sem modelo de tradução instalado ou carregado. */
    ModelUnavailable,
}

sealed interface BatchDecision {
    /** Pode trabalhar. */
    data object Run : BatchDecision

    /** Pode trabalhar, mas descansando entre os itens: [restFactor] × a duração do último item. */
    data class Throttle(val restFactor: Double = 1.0) : BatchDecision

    /**
     * Não pode trabalhar. [stopNow]: interromper também o item em andamento (o resultado incompleto nunca é gravado).
     * [retryAtMs]: instante em que a espera por resfriamento termina, se já estiver contando.
     */
    data class Pause(val reason: PauseReason, val stopNow: Boolean = true, val retryAtMs: Long? = null) : BatchDecision

    val canWork: Boolean get() = this !is Pause
}

/**
 * Regra de decisão para o trabalho de IA que o leitor não está esperando (capítulo pedido e tradução à frente).
 * Guarda só a histerese: depois de pausar por calor, só volta depois de ficar em "leve" ou melhor por [coolDownMs]
 * seguidos; depois de pausar por bateria baixa, só volta com [BATTERY_MARGIN] pontos acima do limite.
 *
 * - [sheddable] (tradução à frente, especulativa): é a primeira a parar, já em "moderado".
 * - Lote pedido: em "moderado" fora da tomada continua descansando entre itens; na tomada para (carga + calor juntos são
 *   a pior combinação para a bateria). Em "severo" ou pior, para e interrompe o item em andamento.
 * Toques do leitor nunca passam por aqui.
 */
class BatchGovernor(
    private val sheddable: Boolean,
    private val coolDownMs: Long = 120_000,
) {
    private var thermalPaused = false
    private var coolSince: Long? = null
    private var batteryPaused = false

    @Synchronized
    fun decide(c: DeviceConditions, s: BatchSettings, now: Long, appActive: Boolean): BatchDecision {
        val t = c.effectiveThermal
        val pauseAt = if (sheddable || c.charging) Thermal.MODERATE else Thermal.SEVERE
        if (t >= pauseAt) {
            thermalPaused = true; coolSince = null
        } else if (thermalPaused) {
            if (t <= Thermal.LIGHT) {
                val since = coolSince ?: now.also { coolSince = it }
                if (now - since >= coolDownMs) { thermalPaused = false; coolSince = null }
            } else coolSince = null
        }
        if (thermalPaused) {
            val reason = if (t >= Thermal.CRITICAL) PauseReason.ThermalCritical else PauseReason.Thermal
            return BatchDecision.Pause(reason, stopNow = true, retryAtMs = coolSince?.plus(coolDownMs))
        }

        val low = !c.charging && c.batteryPercent in 0 until s.minBatteryPercent
        if (low) batteryPaused = true
        else if (batteryPaused && (c.charging || c.batteryPercent < 0 || c.batteryPercent >= s.minBatteryPercent + BATTERY_MARGIN)) batteryPaused = false
        if (batteryPaused) return BatchDecision.Pause(PauseReason.LowBattery, stopNow = true)

        if (c.powerSave && !c.charging) return BatchDecision.Pause(PauseReason.PowerSave, stopNow = true)
        if (s.onlyWhileCharging && !c.charging) return BatchDecision.Pause(PauseReason.WaitingForCharger, stopNow = true)
        if (!appActive) return BatchDecision.Pause(PauseReason.AppInBackground, stopNow = true)

        return if (t >= Thermal.MODERATE) BatchDecision.Throttle(1.0) else BatchDecision.Run
    }

    companion object { const val BATTERY_MARGIN = 3 }
}
