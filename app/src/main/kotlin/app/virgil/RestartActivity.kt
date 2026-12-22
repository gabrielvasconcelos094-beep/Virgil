package app.virgil

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Process

/**
 * Reinicia o Virgil depois de preparar uma restauração. Roda num processo à parte (":restart"): encerra o processo
 * principal e abre o app de novo (em outra tarefa, por isso o taskAffinity vazio no manifesto), que aplica a restauração em [VirgilApplication.onCreate] antes de abrir o banco.
 */
class RestartActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mainPid = intent.getIntExtra(EXTRA_PID, -1)
        if (mainPid > 0 && mainPid != Process.myPid()) Process.killProcess(mainPid)
        packageManager.getLaunchIntentForPackage(packageName)?.let { launch ->
            startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        }
        finish()
    }

    // Encerrar aqui, e não logo após o startActivity: se o processo morre com a abertura em curso, o Android a descarta
    // e o leitor fica na tela inicial (visto no Android 11).
    override fun onDestroy() {
        super.onDestroy()
        Runtime.getRuntime().exit(0)
    }

    companion object {
        private const val EXTRA_PID = "pid"
        const val PROCESS_SUFFIX = ":restart"

        /** Fecha o app e o abre de novo (a restauração preparada é aplicada na abertura). */
        fun restart(context: Context) {
            context.startActivity(
                Intent(context, RestartActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(EXTRA_PID, Process.myPid()),
            )
            (context as? Activity)?.finishAffinity()
            Runtime.getRuntime().exit(0)
        }
    }
}
