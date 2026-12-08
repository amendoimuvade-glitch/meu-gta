package com.motobomba.performance

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/**
 * Reconexão automática do Shizuku ("Dog Mode") — SEM root, SEM serviço em
 * primeiro plano e SEM WorkManager (o app não tem essa dependência).
 *
 * Como funciona, com honestidade sobre o limite do Android sem root:
 * - O app SÓ consegue reconectar sozinho quando o servidor Shizuku ainda
 *   está rodando e o que se perdeu foi a PERMISSÃO: aí basta chamar
 *   Shizuku.requestPermission() de novo (o sistema mostra o diálogo).
 * - Quando o SERVIDOR Shizuku parou (ex.: após reiniciar o celular), NENHUM
 *   app comum consegue ligá-lo sozinho: iniciar o servidor exige o próprio
 *   app Shizuku (pareamento por depuração sem fio) ou um PC com ADB. Não
 *   existe API do Shizuku para iniciar o servidor, e inventar uma seria
 *   mentir. Nesse caso o app detecta a queda, avisa NA TELA (não toast
 *   perdido) e oferece os botões "Abrir o app Shizuku" e
 *   "Tentar reconectar agora".
 *
 * A verificação é leve (pingBinder + checkSelfPermission, ~30 s) e só roda
 * enquanto o app está aberto (Handler parado no onPause). Nada roda em
 * segundo plano.
 */
object ShizukuReconnect {

    const val KEY_AUTO = "shizuku_reconexao_auto"
    const val INTERVALO_MS = 30_000L
    const val PACOTE_SHIZUKU = "moe.shizuku.privileged.api"

    enum class Estado {
        OK,
        SEM_PERMISSAO,
        SERVIDOR_PARADO,
        APP_NAO_INSTALADO,
        NEGADA_PARA_SEMPRE
    }

    fun autoLigada(prefs: SharedPreferences): Boolean =
        prefs.getBoolean(KEY_AUTO, true)

    fun setAuto(prefs: SharedPreferences, ligada: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO, ligada).apply()
    }

    fun appInstalado(context: Context): Boolean = try {
        context.packageManager.getPackageInfo(PACOTE_SHIZUKU, 0)
        true
    } catch (e: Exception) {
        false
    }

    /** Estado atual do Shizuku, usando só API real: pingBinder + checkSelfPermission. */
    fun estado(context: Context): Estado = try {
        if (!Shizuku.pingBinder()) {
            if (!appInstalado(context)) Estado.APP_NAO_INSTALADO else Estado.SERVIDOR_PARADO
        } else if (Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED) {
            Estado.OK
        } else if (Shizuku.shouldShowRequestPermissionRationale()) {
            Estado.NEGADA_PARA_SEMPRE
        } else {
            Estado.SEM_PERMISSAO
        }
    } catch (e: Exception) {
        Estado.SERVIDOR_PARADO
    }

    /**
     * Tenta reconectar AGORA.
     * @return true se a permissão já estava OK ou se o pedido de permissão foi
     * enviado ao sistema; false se a reconexão automática é impossível neste
     * estado (servidor parado, app não instalado, negada para sempre ou
     * Shizuku anterior à v11) — nesses casos o usuário precisa agir
     * manualmente (ver o texto na tela).
     */
    fun tentarReconectar(context: Context): Boolean {
        return try {
            when (estado(context)) {
                Estado.OK -> true
                Estado.SEM_PERMISSAO -> {
                    if (Shizuku.isPreV11()) false
                    else {
                        Shizuku.requestPermission(ShizukuHelper.REQUEST_CODE)
                        true
                    }
                }
                else -> false
            }
        } catch (e: Exception) {
            false
        }
    }
}
