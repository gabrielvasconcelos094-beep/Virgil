package app.virgil.feature.reader

import app.virgil.core.model.power.PauseReason

/** Mensagem ao leitor para o estado da tarefa do capítulo. Sem estimativa de tempo: só o que se sabe. */
internal fun PretranslationState.message(): String? = when (phase) {
    JobPhase.Idle -> null
    JobPhase.Preparing -> "Preparando a tradução do capítulo."
    JobPhase.Running -> if (throttled) "Tradução em andamento, em ritmo reduzido para não aquecer o dispositivo." else "Tradução em andamento."
    JobPhase.Paused -> pause?.message()
    JobPhase.Interrupted -> "A tradução deste capítulo ficou pela metade. Você pode continuar de onde parou."
    JobPhase.Finished -> if (toBlock != null) "Trecho traduzido." else if (errorItems > 0) "Tradução concluída, com $errorItems trechos que o modelo não conseguiu traduzir." else "Tradução concluída."
    JobPhase.Cancelled -> "Tradução cancelada. O que já foi traduzido continua guardado."
}

internal fun PauseReason.message(): String = when (this) {
    PauseReason.Thermal -> "Processamento pausado para reduzir o aquecimento do dispositivo."
    PauseReason.ThermalCritical -> "Seu dispositivo está aquecido. A tradução será retomada quando as condições forem adequadas."
    PauseReason.LowBattery -> "Aguardando bateria suficiente para continuar."
    PauseReason.PowerSave -> "Pausada porque o modo de economia de bateria está ligado."
    PauseReason.WaitingForCharger -> "Aguardando o carregador para continuar."
    PauseReason.AppInBackground -> "Pausada porque o app saiu da tela. Continua quando você voltar."
    PauseReason.Manual -> "Tradução pausada por você."
    PauseReason.ModelUnavailable -> "O modelo de tradução não está disponível. Verifique o modelo instalado e toque em Retomar."
}
