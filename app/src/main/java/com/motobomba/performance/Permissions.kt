package com.motobomba.performance

import android.app.AppOpsManager
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.text.TextUtils

/**
 * Central de permissões: cada permissão que o app realmente precisa,
 * com o motivo em pt-BR e a forma de pedir. Nenhuma é pedida escondida
 * e nenhuma falta é fingida como se tivesse funcionado.
 */
object Permissions {

    data class PermItem(
        val id: String,
        val titulo: String,
        val motivo: String,
        val concedida: (Context) -> Boolean,
        val pedir: (Context) -> Unit
    )

    fun todos(context: Context): List<PermItem> = listOf(
        PermItem(
            id = "shizuku",
            titulo = "Permissão do Shizuku",
            motivo = "Ler dados do celular e aplicar melhorias com a ajuda do Shizuku, sem root.",
            concedida = { ShizukuHelper.temPermissao(it) },
            pedir = { ctx -> ShizukuHelper.pedirPermissao(ctx) }
        ),
        PermItem(
            id = "overlay",
            titulo = "Mostrar por cima de outros apps",
            motivo = "Mostrar a bolinha do Game Turbo com o FPS da tela e a temperatura enquanto você joga.",
            concedida = { Settings.canDrawOverlays(it) },
            pedir = { ctx ->
                ctx.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:${ctx.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        ),
        PermItem(
            id = "write_settings",
            titulo = "Modificar configurações do sistema",
            motivo = "Ajustar o brilho da tela nos modos do Game Turbo (ex.: brilho baixo no modo Bateria).",
            concedida = { Settings.System.canWrite(it) },
            pedir = { ctx ->
                ctx.startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:${ctx.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        ),
        PermItem(
            id = "dnd",
            titulo = "Acesso ao Não Perturbe",
            motivo = "Ligar o Não Perturbe e bloquear chamadas enquanto você joga.",
            concedida = { ctx ->
                (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                    .isNotificationPolicyAccessGranted
            },
            pedir = { ctx ->
                ctx.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        ),
        PermItem(
            id = "notif_listener",
            titulo = "Acesso às notificações",
            motivo = "Bloquear notificações enquanto você joga (o app apaga as notificações que chegam).",
            concedida = { ctx -> listenerAtivo(ctx) },
            pedir = { ctx ->
                ctx.startActivity(
                    Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        ),
        PermItem(
            id = "usage_stats",
            titulo = "Acesso ao uso de apps",
            motivo = "Listar seus jogos instalados e ver quanto tempo você jogou cada um.",
            concedida = { ctx -> usoStatsConcedido(ctx) },
            pedir = { ctx ->
                ctx.startActivity(
                    Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        ),
        PermItem(
            id = "ignore_battery",
            titulo = "Ignorar otimização de bateria (só para este app)",
            motivo = "Deixar o Zach Performance rodando em 2º plano sem o sistema fechar ele sozinho.",
            concedida = { ctx ->
                (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager)
                    .isIgnoringBatteryOptimizations(ctx.packageName)
            },
            pedir = { ctx ->
                ctx.startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:${ctx.packageName}")
                    ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        )
    )

    fun listenerAtivo(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver, "enabled_notification_listeners"
        ) ?: return false
        val esperado = ComponentName(context, BlockerService::class.java).flattenToString()
        return flat.split(":").any { ComponentName.unflattenFromString(it)?.flattenToString() == esperado }
    }

    fun usoStatsConcedido(context: Context): Boolean {
        return try {
            val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                appOps.unsafeCheckOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), context.packageName
                )
            } else {
                @Suppress("DEPRECATION")
                appOps.checkOpNoThrow(
                    AppOpsManager.OPSTR_GET_USAGE_STATS,
                    android.os.Process.myUid(), context.packageName
                )
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            false
        }
    }
}
