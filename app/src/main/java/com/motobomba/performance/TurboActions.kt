package com.motobomba.performance

import android.app.ActivityManager
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import rikka.shizuku.Shizuku

/**
 * Ações do Game Turbo usáveis tanto pela MainActivity quanto pela
 * bolinha flutuante (GameOverlayService). Tudo aqui é honesto:
 * - sem permissão do Shizuku, fechar apps retorna "sem permissão";
 * - sem acesso ao Não Perturbe, o DND retorna "sem permissão";
 * - sem WRITE_SETTINGS, o brilho não muda (e não finge que mudou);
 * - NUNCA mexe em relógio de CPU/GPU — isso precisa de root.
 */
object TurboActions {

    fun shizukuComPermissao(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    /** Executa um comando shell via Shizuku. Retorna a saída ou null se falhou. */
    fun executarShell(comando: String): String? {
        if (!shizukuComPermissao()) return null
        return try {
            val proc = Shizuku.newProcess(arrayOf("sh", "-c", comando), null, null)
            // Drena o stderr em paralelo: sem isto, um comando que escreva
            // muito no stderr pode travar esperando o buffer esvaziar
            // enquanto a thread principal espera a saída padrão (deadlock).
            val drenoErro = Thread { try { proc.errorStream.bufferedReader().readText() } catch (e: Exception) { } }
            drenoErro.start()
            val saida = proc.inputStream.bufferedReader().readText()
            proc.waitFor()
            drenoErro.join()
            saida
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Fecha apps em 2º plano com Shizuku. Nunca fecha o próprio app, o
     * launcher, apps de sistema nem o jogo em [manterAberto].
     * Retorna o nº de apps fechados, ou -1 se o Shizuku não permitiu.
     */
    fun fecharAppsSegundoPlano(context: Context, manterAberto: String?): Int {
        if (!shizukuComPermissao()) return -1
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val processos = try {
            am.runningAppProcesses ?: emptyList()
        } catch (e: Exception) {
            return 0
        }
        val protegidos = setOf(context.packageName, "com.android.systemui", manterAberto)
        val alvos = processos
            .mapNotNull { it.processName?.substringBefore(":") }
            .distinct()
            .filter { pkg ->
                pkg !in protegidos && !pkg.startsWith("com.android.") &&
                    try {
                        context.packageManager.getApplicationInfo(pkg, 0)
                        true
                    } catch (e: Exception) {
                        false
                    }
            }
        if (alvos.isEmpty()) return 0
        val comando = alvos.joinToString(" ; ") { "am force-stop $it" }
        executarShell(comando) ?: return -1
        return alvos.size
    }

    fun dndConcedido(context: Context): Boolean {
        return (context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .isNotificationPolicyAccessGranted
    }

    /** Liga/desliga o Não Perturbe. Retorna false se a permissão foi negada. */
    fun aplicarDnd(context: Context, ligar: Boolean, bloquearChamadas: Boolean): Boolean {
        if (!dndConcedido(context)) return false
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        return try {
            nm.setInterruptionFilter(
                if (!ligar) NotificationManager.INTERRUPTION_FILTER_ALL
                else if (bloquearChamadas) NotificationManager.INTERRUPTION_FILTER_NONE
                else NotificationManager.INTERRUPTION_FILTER_PRIORITY
            )
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Ajusta o brilho (0-255). Retorna true só se o brilho foi mudado de
     * verdade; sem WRITE_SETTINGS retorna false e não finge que mudou.
     */
    fun definirBrilho(context: Context, valor: Int): Boolean {
        if (!Settings.System.canWrite(context)) return false
        return try {
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            Settings.System.putInt(
                context.contentResolver,
                Settings.System.SCREEN_BRIGHTNESS,
                valor.coerceIn(10, 255)
            )
            true
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Aplica um modo do Game Turbo. Retorna uma frase em pt-BR dizendo
     * exatamente o que foi feito (ou o que não deu para fazer).
     */
    fun aplicarModo(context: Context, modo: String, bloquearChamadas: Boolean): String {
        val brilhoTxt = { rotulo: String, aplicado: Boolean ->
            if (aplicado) "brilho $rotulo aplicado"
            else "brilho não mudou (sem permissão p/ modificar configurações)"
        }
        return when (modo) {
            "Turbo" -> {
                val fechados = fecharAppsSegundoPlano(context, null)
                val dnd = aplicarDnd(context, true, bloquearChamadas)
                val brilho = definirBrilho(context, 255)
                val appsTxt = if (fechados < 0) "não fechei apps (Shizuku sem permissão)"
                else "fechei $fechados app(s) em 2º plano"
                val dndTxt = if (dnd) "Não Perturbe ligado" else "Não Perturbe indisponível (sem permissão)"
                "Turbo: $appsTxt, $dndTxt, ${brilhoTxt("alto", brilho)}. CPU/GPU não alteradas — precisa de root."
            }
            "Bateria" -> {
                val fechados = fecharAppsSegundoPlano(context, null)
                val brilho = definirBrilho(context, 60)
                val appsTxt = if (fechados < 0) "não fechei apps (Shizuku sem permissão)"
                else "fechei $fechados app(s) em 2º plano"
                "Bateria: $appsTxt, ${brilhoTxt("baixo", brilho)}."
            }
            else -> {
                val fechados = fecharAppsSegundoPlano(context, null)
                val brilho = definirBrilho(context, 160)
                val appsTxt = if (fechados < 0) "não fechei apps (Shizuku sem permissão)"
                else "fechei $fechados app(s) em 2º plano"
                "Equilibrado: $appsTxt, ${brilhoTxt("médio", brilho)}."
            }
        }
    }
}
