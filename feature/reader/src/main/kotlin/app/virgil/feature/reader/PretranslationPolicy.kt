package app.virgil.feature.reader

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import app.virgil.core.model.Language

/** Dentre os termos pedidos, os que o leitor já conhece (não vale gastar o modelo com eles). */
fun interface KnownWordsFilter {
    suspend fun known(language: Language, keys: Collection<String>): Set<String>
}

/** Diz se a tradução automática deve esperar para poupar o aparelho; null = pode seguir. */
fun interface PowerPolicy {
    fun pauseReason(): String?
}

/** Estado do aparelho que decide a pausa (separado do Android para poder ser testado). */
data class PowerSnapshot(
    val powerSave: Boolean,
    val batteryPercent: Int,
    val charging: Boolean,
    /** PowerManager.THERMAL_STATUS_*; 0 (nenhum) quando o sistema não informa (API < 29). */
    val thermalStatus: Int,
)

object PowerRules {
    const val LOW_BATTERY_PERCENT = 20
    /** THERMAL_STATUS_MODERATE */
    const val THERMAL_MODERATE = 2

    fun reason(s: PowerSnapshot): String? = when {
        s.thermalStatus >= THERMAL_MODERATE -> "o aparelho está aquecido"
        s.powerSave && !s.charging -> "a economia de bateria está ligada"
        s.batteryPercent in 0 until LOW_BATTERY_PERCENT && !s.charging -> "a bateria está baixa"
        else -> null
    }
}

/** Lê bateria, economia de energia e temperatura do aparelho. Não pede nenhuma permissão. */
class DevicePowerPolicy(context: Context) : PowerPolicy {
    private val app = context.applicationContext

    fun snapshot(): PowerSnapshot {
        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val battery: Intent? = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val status = battery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val charging = plugged || status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        val percent = if (level >= 0 && scale > 0) level * 100 / scale else -1
        val thermal = if (Build.VERSION.SDK_INT >= 29) pm?.currentThermalStatus ?: 0 else 0
        return PowerSnapshot(pm?.isPowerSaveMode == true, percent, charging, thermal)
    }

    override fun pauseReason(): String? = runCatching { PowerRules.reason(snapshot()) }.getOrNull()
}
