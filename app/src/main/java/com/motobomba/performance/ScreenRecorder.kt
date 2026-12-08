package com.motobomba.performance

import android.content.Context
import android.content.Intent
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Environment
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Gravação de tela com MediaProjection (sem root).
 * Vídeo apenas, sem áudio. O arquivo fica na pasta de filmes do app.
 * Se algo falhar, quem chama mostra o erro real — a gravação nunca é
 * fingida como se estivesse acontecendo.
 */
class ScreenRecorder(private val context: Context) {

    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var mediaRecorder: MediaRecorder? = null
    private var arquivoAtual: File? = null

    val gravando: Boolean get() = mediaRecorder != null
    val arquivo: File? get() = arquivoAtual

    fun intentCaptura(): Intent {
        val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        return manager.createScreenCaptureIntent()
    }

    /** Chame com o resultCode/data do pedido de captura de tela. */
    fun iniciar(resultCode: Int, data: Intent): Boolean {
        return try {
            val manager = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = manager.getMediaProjection(resultCode, data)
            val metrics = context.resources.displayMetrics
            val largura = metrics.widthPixels
            val altura = metrics.heightPixels
            val densidade = metrics.densityDpi
            val pasta = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), "Zach")
            if (!pasta.exists()) pasta.mkdirs()
            val nome = "gravacao-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".mp4"
            val arquivo = File(pasta, nome)
            val recorder = MediaRecorder().apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(largura, altura)
                setVideoFrameRate(30)
                setVideoEncodingBitRate(5_000_000)
                setOutputFile(arquivo.absolutePath)
                prepare()
            }
            val display = projection.createVirtualDisplay(
                "ZachGravacao", largura, altura, densidade,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                recorder.surface, null, null
            )
            recorder.start()
            mediaProjection = projection
            virtualDisplay = display
            mediaRecorder = recorder
            arquivoAtual = arquivo
            true
        } catch (e: Exception) {
            parar()
            false
        }
    }

    fun parar() {
        try {
            mediaRecorder?.stop()
        } catch (e: Exception) {
        }
        try {
            mediaRecorder?.reset()
            mediaRecorder?.release()
        } catch (e: Exception) {
        }
        try {
            virtualDisplay?.release()
        } catch (e: Exception) {
        }
        try {
            mediaProjection?.stop()
        } catch (e: Exception) {
        }
        mediaRecorder = null
        virtualDisplay = null
        mediaProjection = null
    }
}
