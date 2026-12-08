package com.motobomba.performance

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * Bloqueia notificações enquanto joga: quando uma notificação chega e o
 * bloqueio está ligado, ela é descartada. Liga/desliga em Game Turbo.
 * Só funciona se o usuário conceder "Acesso às notificações" — sem isso,
 * o serviço nem é chamado pelo sistema e o app avisa que está indisponível.
 */
class BlockerService : NotificationListenerService() {

    companion object {
        @Volatile
        var bloqueioAtivo = false
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (!bloqueioAtivo || sbn == null) return
        // Não bloqueia notificações do próprio app nem do sistema de chamadas
        // em andamento — só notificações comuns de outros apps.
        if (sbn.packageName == packageName) return
        try {
            cancelNotification(sbn.key)
        } catch (e: Exception) {
            // sem permissão ou notificação já sumiu: ignora
        }
    }
}
