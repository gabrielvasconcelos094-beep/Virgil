package app.virgil.engine.translation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import app.virgil.core.model.power.BatchDecision
import app.virgil.core.model.power.BatchGovernor
import app.virgil.core.model.power.BatchSettings
import app.virgil.core.model.power.DeviceConditions
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transformLatest
import java.util.concurrent.Executor

/** Fonte das condições do aparelho: leitura imediata e aviso de mudança. Separada do Android para os testes usarem uma falsa. */
interface ConditionSource {
    fun current(): DeviceConditions
    /** Emite quando algo relevante pode ter mudado; só registra ouvintes enquanto houver quem colete. */
    val changes: Flow<Unit>
}

/**
 * Condições reais do aparelho, só com APIs oficiais do Android e sem permissão:
 * - térmico: `PowerManager.currentThermalStatus` e `addThermalStatusListener` (Android 10+); no Android 9 não há API térmica
 *   pública, e resta o sinal de superaquecimento da bateria (`BATTERY_HEALTH_OVERHEAT`);
 * - bateria: `ACTION_BATTERY_CHANGED` (nível, tomada, saúde, temperatura); economia de energia: `isPowerSaveMode` e
 *   `ACTION_POWER_SAVE_MODE_CHANGED`.
 * Não usa `getThermalHeadroom` (muitos aparelhos devolvem NaN e as chamadas têm limite de frequência).
 */
class AndroidConditionSource(context: Context) : ConditionSource {
    private val app = context.applicationContext
    private val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager

    override fun current(): DeviceConditions {
        val b: Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = b?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = b?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = b?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = (b?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val charging = plugged || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val health = b?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN) ?: BatteryManager.BATTERY_HEALTH_UNKNOWN
        val temp = b?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)?.takeIf { it != Int.MIN_VALUE }
        val thermalApi = Build.VERSION.SDK_INT >= 29
        return DeviceConditions(
            thermalStatus = if (thermalApi) pm?.currentThermalStatus ?: 0 else 0,
            thermalApi = thermalApi,
            batteryOverheat = health == BatteryManager.BATTERY_HEALTH_OVERHEAT,
            batteryPercent = if (level >= 0 && scale > 0) level * 100 / scale else -1,
            charging = charging,
            powerSave = pm?.isPowerSaveMode == true,
            batteryTempTenthsC = temp,
        )
    }

    override val changes: Flow<Unit> = callbackFlow {
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { trySend(Unit) }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        app.registerReceiver(receiver, filter)
        var thermal: PowerManager.OnThermalStatusChangedListener? = null
        if (Build.VERSION.SDK_INT >= 29 && pm != null) {
            thermal = PowerManager.OnThermalStatusChangedListener { trySend(Unit) }
            pm.addThermalStatusListener(DirectExecutor, thermal)
        }
        awaitClose {
            runCatching { app.unregisterReceiver(receiver) }
            if (Build.VERSION.SDK_INT >= 29 && thermal != null) pm?.removeThermalStatusListener(thermal)
        }
    }

    private object DirectExecutor : Executor { override fun execute(command: Runnable) = command.run() }
}

/**
 * Decisão atual para um tipo de trabalho ([sheddable] = tradução à frente, o primeiro a ser desligado). Só consulta o
 * aparelho quando algo muda ou quando uma espera por resfriamento termina: não há sondagem periódica.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class BatchGate(
    private val source: ConditionSource,
    private val settings: StateFlow<BatchSettings>,
    private val appActive: StateFlow<Boolean>,
    sheddable: Boolean,
    private val clock: () -> Long = System::currentTimeMillis,
    coolDownMs: Long = 120_000,
) {
    private val governor = BatchGovernor(sheddable, coolDownMs)

    /** Avalia agora (lê o aparelho). */
    fun evaluate(): BatchDecision = governor.decide(source.current(), settings.value, clock(), appActive.value)

    fun conditions(): DeviceConditions = source.current()

    /** Decisões à medida que mudam. Enquanto estiver pausado esperando esfriar, reavalia na hora prevista. */
    val decisions: Flow<BatchDecision> = merge(source.changes, settings.map { }, appActive.map { })
        .onStart { emit(Unit) }
        .transformLatest {
            var d = evaluate()
            emit(d)
            while (d is BatchDecision.Pause && d.retryAtMs != null) {
                delay((d.retryAtMs!! - clock()).coerceAtLeast(0) + 1)
                d = evaluate()
                emit(d)
            }
        }
        .distinctUntilChanged()

    /** Suspende até poder trabalhar (sem consultar o aparelho em intervalos). */
    suspend fun awaitWork(): BatchDecision = decisions.first { it.canWork }
}
