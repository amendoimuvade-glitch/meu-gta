package com.motobomba.performance

import android.content.Context
import android.content.pm.PackageManager
import rikka.shizuku.Shizuku

/** Pequeno ajudante para a Central de permissões consultar o Shizuku. */
object ShizukuHelper {
    const val REQUEST_CODE = 1001

    fun disponivel(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Exception) {
        false
    }

    fun temPermissao(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = try {
        disponivel() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    fun pedirPermissao(@Suppress("UNUSED_PARAMETER") context: Context) {
        if (!disponivel() || Shizuku.isPreV11()) return
        if (temPermissao(context)) return
        if (Shizuku.shouldShowRequestPermissionRationale()) return
        Shizuku.requestPermission(REQUEST_CODE)
    }
}
