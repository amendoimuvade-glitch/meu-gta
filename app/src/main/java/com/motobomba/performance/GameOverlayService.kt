package com.motobomba.performance

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.SharedPreferences
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.TypedValue
import android.view.Choreographer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File

/**
 * Bolinha flutuante do Game Turbo (sobreposição por cima do jogo).
 *
 * - A bolinha (círculo roxo com "Z") fica visível por cima de qualquer
 *   jogo. Pode ser ARRASTADA para qualquer canto da tela.
 * - Um TOQUE na bolinha abre o painel do Game Turbo: FPS + temperatura,
 *   botões de modo (Equilibrado / Bateria / Turbo), fechar apps em 2º
 *   plano e liga/desliga do Não Perturbe. Outro toque no "Fechar painel"
 *   volta para a bolinha.
 * - FPS: medido de verdade com Choreographer (quadros da tela do aparelho;
 *   não é o FPS interno do jogo — isso o app não consegue ler sem root).
 * - Temperatura: lida de /sys/class/thermal; se não der para ler, mostra
 *   "não disponível".
 * - Sem a permissão "Mostrar por cima de outros apps" a bolinha NÃO
 *   aparece — o app avisa isso na tela do Game Turbo e não finge que ligou.
 * Serviço em primeiro plano.
 */
class GameOverlayService : Service(), Choreographer.FrameCallback {

    companion object {
        const val ACTION_STOP = "com.motobomba.performance.STOP_OVERLAY"
        const val CHANNEL_ID = "motobomba_overlay"

        /**
         * Verdadeiro só enquanto o serviço está em primeiro plano de verdade.
         * A MainActivity lê isto para não dizer "bolinha ligada" quando o
         * serviço morreu sem conseguir subir (ex.: sem permissão de overlay).
         */
        @Volatile
        var estaRodando = false
    }

    private var windowManager: WindowManager? = null
    private var bubbleView: TextView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var panelView: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var tvPainelInfo: TextView? = null
    private var tvPainelStatus: TextView? = null
    private var frames = 0
    private var lastFpsTime = 0L
    private var fps = -1
    private var running = false
    private var painelAberto = false
    /** Verdadeiro só se o startForeground() completou sem exceção. */
    private var foregroundOk = false
    private lateinit var prefs: SharedPreferences

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        // Sem permissão de overlay nem adianta subir: a bolinha não pode
        // aparecer e o serviço morreria logo depois. Avisa e desiste aqui,
        // antes do startForeground, em vez de fingir que ligou.
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(
                this,
                "Bolinha não ligada: conceda “Mostrar por cima de outros apps” na Central de permissões.",
                Toast.LENGTH_LONG
            ).show()
            stopSelf()
            return
        }
        // Mesmo arquivo de preferências da MainActivity, para o modo
        // escolhido no app e na bolinha ser o mesmo.
        prefs = getSharedPreferences("motobomba", Context.MODE_PRIVATE)
        criarCanal()
        val notification: Notification = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
                .setContentTitle("Zach Performance")
                .setContentText("Bolinha do Game Turbo ligada")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
                .setContentTitle("Zach Performance")
                .setContentText("Bolinha do Game Turbo ligada")
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .build()
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                // Android 14+: o tipo declarado no manifest (specialUse) é
                // obrigatório aqui; sem ele dá MissingForegroundServiceTypeException.
                startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(1, notification)
            }
            foregroundOk = true
            estaRodando = true
        } catch (e: Exception) {
            // Ex.: o sistema recusou o foreground service (Android 12+ barra
            // início em 2º plano). Tenta a forma legada uma vez; se falhar
            // também, desiste sem crash e sem deixar a bolinha órfã.
            try {
                startForeground(1, notification)
                foregroundOk = true
                estaRodando = true
            } catch (e2: Exception) {
                stopSelf()
                return
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            parar()
            return START_NOT_STICKY
        }
        // O onStartCommand pode chegar mesmo quando o onCreate desistiu
        // (sem overlay ou sem foreground). Sem essas duas condições a
        // bolinha não pode existir: desiste sem tentar o addView.
        if (!foregroundOk || !Settings.canDrawOverlays(this)) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (bubbleView == null) {
            try {
                mostrarBolinha()
            } catch (e: Exception) {
                // Sem permissão de sobreposição: não finge que ligou.
                stopSelf()
                return START_NOT_STICKY
            }
        }
        if (!running) {
            running = true
            lastFpsTime = System.nanoTime()
            frames = 0
            Choreographer.getInstance().postFrameCallback(this)
        }
        return START_STICKY
    }

    private fun criarCanal() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID, "Bolinha do Game Turbo",
                NotificationManager.IMPORTANCE_LOW
            )
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
                .createNotificationChannel(channel)
        }
    }

    private fun dp(valor: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, valor.toFloat(), resources.displayMetrics).toInt()

    // ---------------- Bolinha ----------------

    private fun mostrarBolinha() {
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val bolinha = TextView(this).apply {
            text = "Z"
            textSize = 26f
            gravity = Gravity.CENTER
            setTextColor(0xFFFFFFFF.toInt())
            // Sombra suave para a bolinha se destacar por cima do jogo.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                elevation = dp(4).toFloat()
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(0xFF7C4DFF.toInt())
                setStroke(dp(2), 0xFFFFFFFF.toInt())
            }
        }
        val tamanho = dp(60)
        val params = WindowManager.LayoutParams(
            tamanho, tamanho,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = 16
            y = 200
        }
        // Arrastar: move a bolinha. Toque curto (sem arrastar): abre o painel.
        var xInicial = 0
        var yInicial = 0
        var toqueX = 0f
        var toqueY = 0f
        var arrastou = false
        bolinha.setOnTouchListener { _, evento ->
            when (evento.action) {
                MotionEvent.ACTION_DOWN -> {
                    xInicial = params.x
                    yInicial = params.y
                    toqueX = evento.rawX
                    toqueY = evento.rawY
                    arrastou = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (evento.rawX - toqueX).toInt()
                    val dy = (evento.rawY - toqueY).toInt()
                    if (kotlin.math.abs(dx) > 12 || kotlin.math.abs(dy) > 12) arrastou = true
                    if (arrastou) {
                        params.x = xInicial + dx
                        params.y = yInicial + dy
                        try {
                            windowManager?.updateViewLayout(bolinha, params)
                        } catch (e: Exception) {
                        }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!arrastou) alternarPainel()
                    true
                }
                else -> false
            }
        }
        windowManager?.addView(bolinha, params)
        bubbleView = bolinha
        bubbleParams = params
    }

    // ---------------- Painel do Game Turbo ----------------

    private fun modoAtual(): String = prefs.getString("modo_turbo", "Equilibrado") ?: "Equilibrado"

    private fun alternarPainel() {
        if (painelAberto) fecharPainel() else abrirPainel()
    }

    private fun abrirPainel() {
        val wm = windowManager ?: return
        val painel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(0xF2222222.toInt())
                cornerRadius = dp(16).toFloat()
                setStroke(dp(2), 0xFF7C4DFF.toInt())
            }
        }
        painel.addView(TextView(this).apply {
            text = "Game Turbo — Zach"
            textSize = 19f
            setTextColor(0xFFFFFFFF.toInt())
        })
        tvPainelInfo = TextView(this).apply {
            text = "FPS da tela: não disponível\nTemp: não disponível\nModo: ${modoAtual()}"
            textSize = 16f
            setTextColor(0xFFB388FF.toInt())
        }
        painel.addView(tvPainelInfo)
        // Deixa claro: o FPS medido é o da tela (Choreographer), não o FPS
        // interno do jogo — o app não consegue ler o FPS do jogo sem root.
        painel.addView(TextView(this).apply {
            text = "FPS = quadros da tela do aparelho, não do jogo."
            textSize = 12f
            setTextColor(0xFF999999.toInt())
        })
        tvPainelStatus = TextView(this).apply {
            text = ""
            textSize = 14f
            setTextColor(0xFFCCCCCC.toInt())
        }
        painel.addView(tvPainelStatus)

        val linhaModos = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (modo in listOf("Equilibrado", "Bateria", "Turbo")) {
            val ativo = modo == modoAtual()
            linhaModos.addView(Button(this).apply {
                text = modo
                textSize = 13f
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                // Modo ativo em roxo (#7C4DFF); os outros em cinza escuro.
                // Sem mudar ids: só o visual dos botões criados em código.
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10).toFloat()
                    setColor(if (ativo) 0xFF7C4DFF.toInt() else 0xFF333333.toInt())
                }
                setTextColor(0xFFFFFFFF.toInt())
                setOnClickListener {
                    prefs.edit().putString("modo_turbo", modo).apply()
                    val msg = TurboActions.aplicarModo(this@GameOverlayService, modo, false)
                    tvPainelStatus?.text = msg
                    atualizarTexto()
                    // Toast honesto: mostra o MESMO texto do status, que diz
                    // o que deu e o que não deu para aplicar — nunca "aplicado"
                    // quando uma parte falhou por falta de permissão.
                    Toast.makeText(this@GameOverlayService, msg, Toast.LENGTH_LONG).show()
                    // Redesenha o painel para o destaque roxo ir para o novo modo.
                    fecharPainel()
                    abrirPainel()
                }
            })
        }
        painel.addView(linhaModos)

        painel.addView(Button(this).apply {
            text = "Fechar apps em 2º plano"
            textSize = 15f
            setOnClickListener {
                val n = TurboActions.fecharAppsSegundoPlano(this@GameOverlayService, null)
                tvPainelStatus?.text = if (n < 0) {
                    "Não fechei nada: Shizuku sem permissão. Conceda no app."
                } else {
                    "Fechei $n app(s) em 2º plano."
                }
            }
        })
        painel.addView(Button(this).apply {
            text = "Não Perturbe: ligar/desligar"
            textSize = 15f
            setOnClickListener {
                if (!TurboActions.dndConcedido(this@GameOverlayService)) {
                    tvPainelStatus?.text = "Não Perturbe indisponível: permissão negada. Conceda no app, na Central de permissões."
                    return@setOnClickListener
                }
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val ligado = nm.currentInterruptionFilter != NotificationManager.INTERRUPTION_FILTER_ALL
                val ok = TurboActions.aplicarDnd(this@GameOverlayService, !ligado, false)
                tvPainelStatus?.text = if (ok) {
                    if (!ligado) "Não Perturbe ligado." else "Não Perturbe desligado."
                } else {
                    "Não consegui mudar o Não Perturbe."
                }
            }
        })
        painel.addView(Button(this).apply {
            text = "Fechar painel (volta a bolinha)"
            textSize = 15f
            setOnClickListener { fecharPainel() }
        })

        val params = WindowManager.LayoutParams(
            dp(300), WindowManager.LayoutParams.WRAP_CONTENT,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
            else
                @Suppress("DEPRECATION")
                WindowManager.LayoutParams.TYPE_PHONE,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = (bubbleParams?.x ?: 16) + dp(70)
            y = (bubbleParams?.y ?: 200)
        }
        try {
            wm.addView(painel, params)
        } catch (e: Exception) {
            return
        }
        panelView = painel
        panelParams = params
        painelAberto = true
        atualizarTexto()
    }

    private fun fecharPainel() {
        try {
            panelView?.let { windowManager?.removeView(it) }
        } catch (e: Exception) {
        }
        panelView = null
        panelParams = null
        // Sem isto as referências ficavam apontando para views já removidas
        // e o atualizarTexto() continuava postando nelas (vazamento leve).
        tvPainelInfo = null
        tvPainelStatus = null
        painelAberto = false
    }

    // ---------------- FPS + temperatura ----------------

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        frames++
        val agora = System.nanoTime()
        val decorridoMs = (agora - lastFpsTime) / 1_000_000
        if (decorridoMs >= 1000) {
            fps = (frames * 1000 / decorridoMs).toInt()
            frames = 0
            lastFpsTime = agora
            atualizarTexto()
        }
        Choreographer.getInstance().postFrameCallback(this)
    }

    private fun atualizarTexto() {
        val temp = lerTemperaturaC()
        val tempTxt = if (temp != null) "${"%.1f".format(temp)}°C" else "não disponível"
        // FPS ainda sem medição: "não disponível", nunca um número inventado.
        val fpsTxt = if (fps >= 0) "$fps FPS" else "não disponível"
        tvPainelInfo?.post {
            tvPainelInfo?.text = "FPS da tela: $fpsTxt\nTemp: $tempTxt\nModo: ${modoAtual()}"
        }
    }

    private fun lerTemperaturaC(): Double? {
        return try {
            val dir = File("/sys/class/thermal")
            val zonas = dir.listFiles { f -> f.name.startsWith("thermal_zone") } ?: return null
            var max: Double? = null
            for (zona in zonas) {
                try {
                    val celsius = File(zona, "temp").readText().trim().toLong() / 1000.0
                    if (celsius in 20.0..110.0 && (max == null || celsius > max!!)) max = celsius
                } catch (e: Exception) {
                }
            }
            max
        } catch (e: Exception) {
            null
        }
    }

    private fun parar() {
        running = false
        Choreographer.getInstance().removeFrameCallback(this)
        fecharPainel()
        try {
            bubbleView?.let { windowManager?.removeView(it) }
        } catch (e: Exception) {
        }
        bubbleView = null
        bubbleParams = null
        stopSelf()
    }

    override fun onDestroy() {
        estaRodando = false
        parar()
        super.onDestroy()
    }
}
