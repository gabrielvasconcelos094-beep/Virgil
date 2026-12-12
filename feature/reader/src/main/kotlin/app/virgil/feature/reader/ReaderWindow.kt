package app.virgil.feature.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import app.virgil.core.model.ReadingPreferences

private fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

/**
 * Brilho e "manter a tela ligada" só enquanto uma tela de leitura está aberta: ao sair, a janela volta ao que era.
 * (Sem Activity, como nos testes de tela, não faz nada.)
 */
@Composable
internal fun ReaderWindowEffects(reading: ReadingPreferences?) {
    val window = LocalContext.current.findActivity()?.window ?: return
    val keepOn = reading?.keepScreenOn == true
    val brightness = reading?.brightness?.takeIf { it >= 0.05f }
    DisposableEffect(window, keepOn, brightness) {
        val previous = window.attributes.screenBrightness
        if (keepOn) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        if (brightness != null) window.attributes = window.attributes.also { it.screenBrightness = brightness }
        onDispose {
            if (keepOn) window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (brightness != null) window.attributes = window.attributes.also { it.screenBrightness = previous }
        }
    }
}
