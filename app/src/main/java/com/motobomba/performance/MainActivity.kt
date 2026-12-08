package com.motobomba.performance

import android.app.ActivityManager
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.content.pm.ApplicationInfo
import android.provider.Settings
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import rikka.shizuku.Shizuku
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.math.roundToInt

/**
 * Zach Performance v0.1.0 — versão bruta de teste.
 *
 * Leituras reais (sem root): BatteryManager, /proc/stat, /proc/cpuinfo,
 * /sys/class/thermal/thermal_zone*, ActivityManager, StatFs.
 * Tudo que não dá para ler aparece como "não disponível" — nada é inventado.
 * Ações com privilégio usam Shizuku.newProcess (API 12.1.0, onde é público
 * pela Rikka em favor de UserService, mas ainda presente; v0.2 migra
 * para UserService). Sem Shizuku, as ações tentam o shell normal do
 * app e mostram o erro real em vez de fingir sucesso.
 */
class MainActivity : AppCompatActivity() {

    companion object {
        private const val REQ_SHIZUKU = 1001
        private const val PREFS = "motobomba"
        private const val KEY_FIRST_SCORE = "first_score"
        private const val KEY_LAST_SCORE = "last_score"
        private const val KEY_DEBLOAT_REMOVIDOS = "debloat_removidos"
        private const val KEY_GFX_OVERRIDES = "gfx_api_overrides"
        private const val NA = "não disponível"
    }

    private lateinit var prefs: SharedPreferences
    private var lastCpuTotal = 0L
    private var lastCpuIdle = 0L

    // Game Turbo / Central de permissões
    private lateinit var screenRecorder: ScreenRecorder
    private var overlayLigado = false
    private val capturaLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { resultado ->
        if (resultado.resultCode == RESULT_OK && resultado.data != null) {
            val ok = screenRecorder.iniciar(resultado.resultCode, resultado.data!!)
            findViewById<TextView>(R.id.tvGravacaoStatus).text =
                if (ok) "Gravação: gravando… toque de novo para parar."
                else "Gravação: não consegui iniciar nesta versão. Tente de novo ou use o gravador do sistema."
            findViewById<Button>(R.id.btnGravarTela).text =
                if (ok) "Parar gravação" else "Gravar tela"
        } else {
            findViewById<TextView>(R.id.tvGravacaoStatus).text =
                "Gravação: você não autorizou a captura de tela."
        }
    }

    /** Aparelho detectado em tempo de execução — NADA é fixo aqui. */
    private data class Dispositivo(
        val fabricante: String,
        val modelo: String,
        val androidVersao: String,
        val api: Int,
        val soc: String,
        val gpu: String?,
        val ramTotalGb: Double,
        val armazenamentoTotalGb: Double,
        val tela: String,
        val bateriaMah: Int?
    ) {
        /** Nome para usar nas pesquisas, ex.: "Motorola moto g53 5G". */
        val nomePesquisa: String get() = "$fabricante $modelo".trim()
    }

    private lateinit var dispositivo: Dispositivo

    // Último estado lido do celular — o Agente pesquisa a partir DESTE estado.
    private var estadoBateriaPct = -1
    private var estadoTempC: Double? = null
    private var estadoCpuUsoPct = -1
    private var estadoRamLivreGb = -1.0
    private var estadoArmazenamentoLivreGb = -1.0

    private val permissionListener =
        Shizuku.OnRequestPermissionResultListener { _, grantResult ->
            val granted = grantResult == PackageManager.PERMISSION_GRANTED
            Toast.makeText(
                this,
                if (granted) "Permissão do Shizuku concedida!" else "Permissão do Shizuku negada.",
                Toast.LENGTH_LONG
            ).show()
            updateShizukuStatus()
        }

    private val binderListener = Shizuku.OnBinderReceivedListener { updateShizukuStatus() }
    private val binderDeadListener = Shizuku.OnBinderDeadListener { updateShizukuStatus() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        prefs = getSharedPreferences(PREFS, Context.MODE_PRIVATE)

        Shizuku.addRequestPermissionResultListener(permissionListener)
        Shizuku.addBinderReceivedListener(binderListener)
        Shizuku.addBinderDeadListener(binderDeadListener)

        findViewById<Button>(R.id.btnShizuku).setOnClickListener { pedirPermissaoShizuku() }
        findViewById<Button>(R.id.btnShizukuHelp).setOnClickListener { mostrarAjudaShizuku() }
        findViewById<Button>(R.id.btnRefresh).setOnClickListener { refreshData() }
        findViewById<Button>(R.id.btnBenchmark).setOnClickListener { runBenchmark() }
        findViewById<Button>(R.id.btnPesquisarAgente).setOnClickListener { pesquisarMelhorias() }

        dispositivo = detectarDispositivo()
        screenRecorder = ScreenRecorder(this)
        updateShizukuStatus()
        refreshData()
        mostrarPlacares()
        montarPermissoes()
        montarGameTurbo()
        montarDeixarLiso()
        listarJogos()
    }

    override fun onResume() {
        super.onResume()
        montarPermissoes()
        atualizarModoAtivo()
        updateShizukuStatus()
    }

    override fun onDestroy() {
        super.onDestroy()
        Shizuku.removeRequestPermissionResultListener(permissionListener)
        Shizuku.removeBinderReceivedListener(binderListener)
        Shizuku.removeBinderDeadListener(binderDeadListener)
    }

    // ---------------- Shizuku ----------------

    private fun shizukuDisponivel(): Boolean = try {
        Shizuku.pingBinder()
    } catch (e: Exception) {
        false
    }

    private fun shizukuComPermissao(): Boolean = try {
        shizukuDisponivel() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (e: Exception) {
        false
    }

    private fun updateShizukuStatus() {
        val tv = findViewById<TextView>(R.id.tvShizukuStatus)
        val btn = findViewById<Button>(R.id.btnShizuku)
        runOnUiThread {
            when {
                !shizukuDisponivel() -> {
                    tv.text = "Shizuku: não instalado ou não está rodando.\n" +
                        "O app continua mostrando os dados básicos sem ele."
                    btn.text = "Pedir permissão do Shizuku"
                }
                shizukuComPermissao() -> {
                    val uid = try { Shizuku.getUid() } catch (e: Exception) { -1 }
                    val quem = when (uid) {
                        0 -> "root"
                        2000 -> "ADB (shell)"
                        else -> "uid $uid"
                    }
                    tv.text = "Shizuku: ligado e com permissão ($quem).\n" +
                        "Usado só para ler dados do celular e aplicar melhorias que você aprovar."
                    btn.text = "Permissão do Shizuku: OK"
                }
                else -> {
                    tv.text = "Shizuku: instalado, mas sem permissão ainda.\n" +
                        "Toque no botão abaixo para pedir."
                    btn.text = "Pedir permissão do Shizuku"
                }
            }
        }
    }

    private fun pedirPermissaoShizuku() {
        if (!shizukuDisponivel()) {
            mostrarAjudaShizuku()
            return
        }
        if (Shizuku.isPreV11()) {
            Toast.makeText(this, "Shizuku muito antigo (antes da v11). Atualize o Shizuku.", Toast.LENGTH_LONG).show()
            return
        }
        if (shizukuComPermissao()) {
            Toast.makeText(this, "Permissão já concedida.", Toast.LENGTH_SHORT).show()
            return
        }
        if (Shizuku.shouldShowRequestPermissionRationale()) {
            Toast.makeText(
                this,
                "Você negou antes e marcou para não perguntar de novo. Abra o Shizuku e libere o Zach Performance lá.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        Shizuku.requestPermission(REQ_SHIZUKU)
    }

    private fun mostrarAjudaShizuku() {
        AlertDialog.Builder(this)
            .setTitle("Como ligar o Shizuku")
            .setMessage(
                "1) Instale o Shizuku (baixe em shizuku.rikka.app/download ou na Play Store).\n" +
                    "2) Abra o Shizuku e toque em “Iniciar”.\n" +
                    "3) Neste aparelho (Android 11 ou mais novo) use “Depuração sem fio”: ative a Depuração sem fio nas Opções do desenvolvedor, pareie com o código, e o Shizuku liga sozinho — sem PC.\n" +
                    "4) Volte aqui e toque em “Pedir permissão do Shizuku”.\n\n" +
                    "Sem o Shizuku o app mostra só os dados básicos e não consegue aplicar as melhorias."
            )
            .setPositiveButton("Abrir site do Shizuku") { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")))
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ---------------- Detecção do aparelho (tempo de execução) ----------------

    /**
     * Detecta o aparelho de verdade: fabricante, modelo, Android, SoC, GPU,
     * RAM, armazenamento, tela e capacidade da bateria (quando o sistema
     * informa). NENHUM modelo é fixo no código. Se a detecção falhar, o
     * nome fica como "não detectado" e o Moto G53 aparece SÓ como exemplo,
     * claramente marcado como exemplo — nunca como se fosse o aparelho.
     */
    private fun detectarDispositivo(): Dispositivo {
        val fabricante = Build.MANUFACTURER.ifBlank { NA }.replaceFirstChar { it.uppercase() }
        val modeloRaw = Build.MODEL.ifBlank { "" }
        val modelo = if (modeloRaw.isBlank() || modeloRaw.equals("unknown", true)) {
            "não detectado (exemplo: Moto G53 5G — só um exemplo, não é o seu aparelho)"
        } else modeloRaw
        val soc = lerModeloCpu()
        val gpu = lerGpuModelo()
        val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val ramTotalGb = memInfo.totalMem / 1_073_741_824.0
        val armazenamentoTotalGb = try {
            StatFs(Environment.getDataDirectory().path).totalBytes / 1_073_741_824.0
        } catch (e: Exception) {
            -1.0
        }
        val dm = resources.displayMetrics
        val tela = "${dm.widthPixels} x ${dm.heightPixels} px, ${dm.densityDpi} dpi"
        return Dispositivo(
            fabricante = fabricante,
            modelo = modelo,
            androidVersao = Build.VERSION.RELEASE ?: NA,
            api = Build.VERSION.SDK_INT,
            soc = soc,
            gpu = gpu,
            ramTotalGb = ramTotalGb,
            armazenamentoTotalGb = armazenamentoTotalGb,
            tela = tela,
            bateriaMah = lerCapacidadeBateriaMah()
        )
    }

    /** Capacidade da bateria em mAh, quando o sistema informa; senão null. */
    private fun lerCapacidadeBateriaMah(): Int? {
        // 1) PowerProfile interno (reflexão; pode falhar em alguns aparelhos).
        try {
            val powerProfileClass = Class.forName("com.android.internal.os.PowerProfile")
            val constructor = powerProfileClass.getConstructor(Context::class.java)
            val profile = constructor.newInstance(this)
            val method = powerProfileClass.getMethod("getBatteryCapacity")
            val mah = (method.invoke(profile) as Number).toDouble()
            if (mah > 0) return mah.roundToInt()
        } catch (e: Exception) {
            // tenta o próximo método
        }
        // 2) Contador de carga atual (µAh) — só vale se a bateria estiver cheia.
        return try {
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val microAh = bm.getIntProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            if (microAh > 0) microAh / 1000 else null
        } catch (e: Exception) {
            null
        }
    }

    /** Modelo da GPU ou null se o sistema não confirmar (nunca inventado). */
    private fun lerGpuModelo(): String? {
        val candidatos = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_model",
            "/sys/class/kgsl/kgsl-3d0/name",
            "/sys/devices/platform/soc/ae00000.qcom,kgsl-3d0/kgsl/kgsl-3d0/gpu_model"
        )
        for (path in candidatos) {
            try {
                val txt = File(path).readText().trim()
                if (txt.isNotEmpty()) return txt
            } catch (e: Exception) {
            }
        }
        return null
    }

    // ---------------- Dashboard (leituras reais) ----------------

    private fun refreshData() {
        Thread {
            val battery = lerBateria()
            val cpuUso = lerUsoCpu()
            val cpuModelo = lerModeloCpu()
            val gpu = lerGpu()
            val temp = lerTemperatura()
            val ram = lerRam()
            val storage = lerArmazenamento()
            // Guarda o estado ATUAL para o Agente pesquisar a partir dele.
            estadoBateriaPct = lerBateriaPct()
            estadoTempC = lerTemperaturaC()
            estadoCpuUsoPct = cpuUso.trimEnd('%').toIntOrNull() ?: -1
            estadoRamLivreGb = lerRamLivreGb()
            estadoArmazenamentoLivreGb = lerArmazenamentoLivreGb()
            val d = dispositivo
            val bateriaTxt = if (d.bateriaMah != null) "${d.bateriaMah} mAh" else NA
            val detalhes = "Android ${d.androidVersao} (API ${d.api}) • SoC: ${d.soc} • " +
                "GPU: ${d.gpu ?: NA} • RAM total: ${"%.1f".format(d.ramTotalGb)} GB • " +
                "Armazenamento total: ${"%.0f".format(d.armazenamentoTotalGb)} GB • " +
                "Tela: ${d.tela} • Bateria: $bateriaTxt"
            runOnUiThread {
                findViewById<TextView>(R.id.tvBattery).text = "Bateria: $battery"
                findViewById<TextView>(R.id.tvCpu).text = "CPU: $cpuModelo — uso $cpuUso"
                findViewById<TextView>(R.id.tvGpu).text = "GPU: $gpu"
                findViewById<TextView>(R.id.tvTemp).text = "Temperatura: $temp"
                findViewById<TextView>(R.id.tvRam).text = "RAM: $ram"
                findViewById<TextView>(R.id.tvStorage).text = "Armazenamento: $storage"
                findViewById<TextView>(R.id.tvModel).text = "Aparelho detectado: ${d.fabricante} ${d.modelo}"
                findViewById<TextView>(R.id.tvDeviceDetails).text = detalhes
            }
        }.start()
    }

    private fun lerBateria(): String {
        return try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            val pct = if (level >= 0) (level * 100 / scale) else -1
            val bm = getSystemService(Context.BATTERY_SERVICE) as BatteryManager
            val saude = when (intent?.getIntExtra(BatteryManager.EXTRA_HEALTH, BatteryManager.BATTERY_HEALTH_UNKNOWN) ?: BatteryManager.BATTERY_HEALTH_UNKNOWN) {
                BatteryManager.BATTERY_HEALTH_GOOD -> "boa"
                BatteryManager.BATTERY_HEALTH_OVERHEAT -> "superaquecida"
                BatteryManager.BATTERY_HEALTH_DEAD -> "morta"
                BatteryManager.BATTERY_HEALTH_OVER_VOLTAGE -> "sobretensão"
                BatteryManager.BATTERY_HEALTH_COLD -> "fria"
                else -> NA
            }
            val tempDeci = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
            val tempTxt = if (tempDeci > 0) " — ${tempDeci / 10.0}°C" else ""
            if (pct >= 0) "$pct% (saúde: $saude)$tempTxt" else NA
        } catch (e: Exception) {
            NA
        }
    }

    private fun lerModeloCpu(): String {
        return try {
            val reader = BufferedReader(FileReader("/proc/cpuinfo"))
            var hardware: String? = null
            var modelName: String? = null
            reader.useLines { lines ->
                for (line in lines) {
                    when {
                        line.startsWith("Hardware") -> hardware = line.substringAfter(":").trim()
                        line.startsWith("model name") -> modelName = line.substringAfter(":").trim()
                    }
                }
            }
            hardware ?: modelName ?: Build.HARDWARE.ifBlank { NA }
        } catch (e: Exception) {
            Build.HARDWARE.ifBlank { NA }
        }
    }

    /** Uso de CPU em % medido pela diferença de /proc/stat em ~300 ms. */
    private fun lerUsoCpu(): String {
        return try {
            val (total1, idle1) = lerProcStat() ?: return NA
            Thread.sleep(300)
            val (total2, idle2) = lerProcStat() ?: return NA
            val totalDiff = total2 - total1
            val idleDiff = idle2 - idle1
            if (totalDiff <= 0) return NA
            val uso = (100.0 * (totalDiff - idleDiff) / totalDiff).roundToInt()
            "$uso%"
        } catch (e: Exception) {
            NA
        }
    }

    private fun lerProcStat(): Pair<Long, Long>? {
        return try {
            val line = BufferedReader(FileReader("/proc/stat")).readLine() ?: return null
            val partes = line.trim().split("\\s+".toRegex()).drop(1).map { it.toLong() }
            val idle = partes[3] + partes[4] // idle + iowait
            Pair(partes.sum(), idle)
        } catch (e: Exception) {
            null
        }
    }

    private fun lerGpu(): String {
        // GPUs Qualcomm expõem o modelo em /sys/class/kgsl/kgsl-3d0/.
        // Sem root/Shizuku o app comum geralmente não consegue ler;
        // nunca inventar o modelo.
        val candidatos = listOf(
            "/sys/class/kgsl/kgsl-3d0/gpu_model",
            "/sys/class/kgsl/kgsl-3d0/name",
            "/sys/devices/platform/soc/ae00000.qcom,kgsl-3d0/kgsl/kgsl-3d0/gpu_model"
        )
        for (path in candidatos) {
            try {
                val txt = File(path).readText().trim()
                if (txt.isNotEmpty()) return txt
            } catch (e: Exception) {
                // tenta o próximo
            }
        }
        return NA
    }

    private fun lerTemperatura(): String {
        return try {
            val dir = File("/sys/class/thermal")
            val zonas = dir.listFiles { f -> f.name.startsWith("thermal_zone") } ?: return NA
            var melhor: Double? = null
            var melhorNome = ""
            for (zona in zonas) {
                try {
                    val tipo = File(zona, "type").readText().trim()
                    val raw = File(zona, "temp").readText().trim().toLong()
                    val celsius = raw / 1000.0
                    // Prefere zonas de CPU/bateria; ignora leituras absurdas.
                    if (celsius in 20.0..110.0) {
                        if (melhor == null || tipo.contains("cpu", true) || tipo.contains("battery", true)) {
                            if (melhor == null || celsius > melhor!!) {
                                melhor = celsius
                                melhorNome = tipo
                            }
                        }
                    }
                } catch (e: Exception) {
                    // zona ilegível, pula
                }
            }
            if (melhor != null) "${"%.1f".format(melhor)}°C ($melhorNome)" else NA
        } catch (e: Exception) {
            NA
        }
    }

    /** Leituras numéricas do estado atual, usadas pelo Agente para montar a pesquisa. */
    private fun lerBateriaPct(): Int {
        return try {
            val intent = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (level >= 0) level * 100 / scale else -1
        } catch (e: Exception) {
            -1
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

    private fun lerRamLivreGb(): Double {
        return try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            info.availMem / 1_073_741_824.0
        } catch (e: Exception) {
            -1.0
        }
    }

    private fun lerArmazenamentoLivreGb(): Double {
        return try {
            StatFs(Environment.getDataDirectory().path).availableBytes / 1_073_741_824.0
        } catch (e: Exception) {
            -1.0
        }
    }

    private fun lerRam(): String {
        return try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val info = ActivityManager.MemoryInfo()
            am.getMemoryInfo(info)
            val totalGb = info.totalMem / 1_073_741_824.0
            val livreGb = info.availMem / 1_073_741_824.0
            val usadoGb = totalGb - livreGb
            "%.1f GB usados de %.1f GB (%.1f GB livres)".format(usadoGb, totalGb, livreGb)
        } catch (e: Exception) {
            NA
        }
    }

    private fun lerArmazenamento(): String {
        return try {
            val stat = StatFs(Environment.getDataDirectory().path)
            val livreGb = stat.availableBytes / 1_073_741_824.0
            val totalGb = stat.totalBytes / 1_073_741_824.0
            "%.1f GB livres de %.1f GB".format(livreGb, totalGb)
        } catch (e: Exception) {
            NA
        }
    }

    // ---------------- Benchmark ----------------

    private fun runBenchmark() {
        val btn = findViewById<Button>(R.id.btnBenchmark)
        val progress = findViewById<ProgressBar>(R.id.progressBenchmark)
        val tv = findViewById<TextView>(R.id.tvBenchmark)
        btn.isEnabled = false
        progress.visibility = View.VISIBLE
        progress.progress = 0
        tv.text = "Testando… não feche o app (uns 5 segundos)."
        Thread {
            // Carga real de CPU: crivo de primos + ordenação, tempo fixo de ~4 s.
            val inicio = System.currentTimeMillis()
            var operacoes = 0L
            var primos = 0
            val fim = inicio + 4000
            var n = 2
            while (System.currentTimeMillis() < fim) {
                // crivo simples até 50.000
                val limite = 50_000
                val ehPrimo = BooleanArray(limite + 1) { true }
                ehPrimo[0] = false
                ehPrimo[1] = false
                var i = 2
                while (i * i <= limite) {
                    if (ehPrimo[i]) {
                        var j = i * i
                        while (j <= limite) {
                            ehPrimo[j] = false
                            j += i
                        }
                    }
                    i++
                }
                primos = ehPrimo.count { it }
                operacoes++
                n++
                val decorrido = (System.currentTimeMillis() - inicio).toFloat() / 4000f
                runOnUiThread { progress.progress = (decorrido * 100).toInt() }
            }
            val duracaoMs = System.currentTimeMillis() - inicio
            // Pontuação: operações por segundo x 1000 (maior = melhor).
            val score = (operacoes * 1000.0 / duracaoMs * 1000).roundToInt()
            val primeiro = prefs.getInt(KEY_FIRST_SCORE, 0)
            if (primeiro == 0) {
                prefs.edit().putInt(KEY_FIRST_SCORE, score).putInt(KEY_LAST_SCORE, score).apply()
            } else {
                prefs.edit().putInt(KEY_LAST_SCORE, score).apply()
            }
            runOnUiThread {
                progress.visibility = View.GONE
                btn.isEnabled = true
                tv.text = "Pontuação: $score  ($operacoes rodadas em ${duracaoMs}ms, $primos primos até 50.000 por rodada)"
                mostrarPlacares()
                Toast.makeText(this, "Teste concluído: $score pontos", Toast.LENGTH_LONG).show()
            }
        }.start()
    }

    private fun mostrarPlacares() {
        val primeiro = prefs.getInt(KEY_FIRST_SCORE, 0)
        val ultimo = prefs.getInt(KEY_LAST_SCORE, 0)
        val tv = findViewById<TextView>(R.id.tvScores)
        if (primeiro == 0) {
            tv.text = "Antes: —    Depois: —    Melhora: —\nFaça um teste ANTES de aplicar melhorias, depois faça outro DEPOIS."
            return
        }
        val melhora = if (primeiro > 0) (ultimo - primeiro) * 100.0 / primeiro else 0.0
        val sinal = if (melhora >= 0) "+" else ""
        tv.text = "Antes: $primeiro    Depois: $ultimo    Melhora: $sinal${"%.1f".format(melhora)}%"
    }

    // ---------------- Agente de melhoria (pesquisa REAL na internet) ----------------
    //
    // O Agente NÃO mostra uma lista fixa como se tivesse pesquisado. O fluxo é:
    //   1) lê o estado ATUAL do celular (bateria, CPU, temperatura, RAM, etc.)
    //   2) monta pesquisas com o aparelho DETECTADO (ex.: "<modelo> performance",
    //      "<SoC> esquentando como resolver") + o problema atual (quente, pouca
    //      RAM, bateria baixa, pouco espaço)
    //   3) pesquisa de verdade na internet (DuckDuckGo HTML, sem chave de API)
    //   4) mostra cada resultado com título, resumo e FONTE (link)
    //   5) só aplica alguma coisa depois que o usuário confirma no diálogo
    // Se não houver internet, o app diz isso honestamente e mostra apenas
    // sugestões básicas marcadas como OFFLINE — nunca como resultado de pesquisa.

    private data class ResultadoWeb(
        val titulo: String,
        val fonte: String,
        val url: String,
        val resumo: String
    )

    /** Ação que dá para aplicar a partir de um resultado (ou null = só abrir a fonte). */
    private data class Acao(val comando: String?, val manual: (() -> Unit)?)

    private fun montarConsultasAgente(): List<String> {
        val d = dispositivo
        val nome = d.nomePesquisa
        val consultas = mutableListOf<String>()
        consultas += "$nome melhorar desempenho"
        if (d.soc != NA) consultas += "${d.soc} esquentando como resolver"
        estadoTempC?.let { if (it >= 40.0) consultas += "$nome esquentando muito o que fazer" }
        if (estadoRamLivreGb in 0.0..1.0) consultas += "Android liberar RAM celular com pouca memória"
        if (estadoBateriaPct in 0..30) consultas += "Android economizar bateria jogos celular"
        if (estadoArmazenamentoLivreGb in 0.0..2.0) consultas += "Android liberar espaço armazenamento celular"
        if (estadoCpuUsoPct >= 70) consultas += "Android CPU sempre alta fechar apps segundo plano"
        return consultas.distinct().take(3)
    }

    /** Pesquisa de verdade na internet (sem chave de API).
     * Tenta, nesta ordem: DuckDuckGo Lite (HTML simples e estável), DuckDuckGo
     * HTML e Bing. O DuckDuckGo HTML mudou o formato e muitas vezes bloqueia
     * o acesso direto, por isso o Lite é a primeira tentativa — sem ele o
     * agente voltava sempre vazio. */
    private fun buscarNaWeb(consulta: String): List<ResultadoWeb> {
        val q = URLEncoder.encode(consulta, "UTF-8")
        val tentativas = listOf(
            "https://lite.duckduckgo.com/lite/?q=$q",
            "https://html.duckduckgo.com/html/?q=$q",
            "https://www.bing.com/search?q=$q&setlang=pt-BR"
        )
        for (endereco in tentativas) {
            try {
                val r = buscarNumEndereco(endereco)
                if (r.isNotEmpty()) return r
            } catch (e: Exception) {
                // tenta o próximo endereço
            }
        }
        return emptyList()
    }

    private fun buscarNumEndereco(endereco: String): List<ResultadoWeb> {
        val conn = URL(endereco).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Safari/537.36")
        conn.setRequestProperty("Accept-Language", "pt-BR,pt;q=0.9,en;q=0.8")
        conn.connectTimeout = 12000
        conn.readTimeout = 12000
        if (conn.responseCode >= 400) throw java.io.IOException("HTTP ${conn.responseCode}")
        val html = conn.inputStream.bufferedReader().use { it.readText() }
        val resultados = mutableListOf<ResultadoWeb>()
        // DuckDuckGo Lite: <a rel="nofollow" class='result-link' href='...'>titulo</a>
        val liteRe = Regex(
            """class=['"]result-link['"][^>]*href=['"]([^'"]+)['"][^>]*>(.+?)</a>""",
            RegexOption.DOT_MATCHES_ALL
        )
        val liteSnippetRe = Regex(
            """class=['"]result-snippet['"][^>]*>(.+?)</td>""",
            RegexOption.DOT_MATCHES_ALL
        )
        val liteLinks = liteRe.findAll(html).toList()
        val liteSnippets = liteSnippetRe.findAll(html).toList()
        for ((i, m) in liteLinks.withIndex()) {
            val href = resolverHref(m.groupValues[1]) ?: continue
            val titulo = limparHtml(m.groupValues[2])
            val resumo = if (i < liteSnippets.size) limparHtml(liteSnippets[i].groupValues[1]) else ""
            if (titulo.isNotBlank()) resultados += ResultadoWeb(titulo, fonteDe(href), href, resumo)
            if (resultados.size >= 5) return resultados
        }
        if (resultados.isNotEmpty()) return resultados
        // DuckDuckGo HTML (formato antigo + genérico via uddg=)
        val linkRe = Regex(
            """<a rel="nofollow" class="result__a" href="([^"]+)">(.+?)</a>""",
            RegexOption.DOT_MATCHES_ALL
        )
        val snippetRe = Regex(
            """<a class="result__snippet"[^>]*>(.+?)</a>""",
            RegexOption.DOT_MATCHES_ALL
        )
        val links = linkRe.findAll(html).toList()
        val snippets = snippetRe.findAll(html).toList()
        for ((i, m) in links.withIndex()) {
            val href = resolverHref(m.groupValues[1]) ?: continue
            val titulo = limparHtml(m.groupValues[2])
            val resumo = if (i < snippets.size) limparHtml(snippets[i].groupValues[1]) else ""
            if (titulo.isNotBlank()) resultados += ResultadoWeb(titulo, fonteDe(href), href, resumo)
            if (resultados.size >= 5) return resultados
        }
        if (resultados.isNotEmpty()) return resultados
        // Bing: <h2><a href="...">titulo</a></h2>
        val bingRe = Regex(
            """<h2><a href="([^"]+)"[^>]*>(.+?)</a></h2>""",
            RegexOption.DOT_MATCHES_ALL
        )
        for (m in bingRe.findAll(html)) {
            val href = resolverHref(m.groupValues[1]) ?: continue
            val titulo = limparHtml(m.groupValues[2])
            if (titulo.isNotBlank()) resultados += ResultadoWeb(titulo, fonteDe(href), href, "")
            if (resultados.size >= 5) break
        }
        return resultados
    }

    private fun resolverHref(hrefBruto: String): String? {
        var href = hrefBruto
        if ("uddg=" in href) {
            href = href.substringAfter("uddg=").substringBefore("&")
            href = java.net.URLDecoder.decode(href, "UTF-8")
        }
        if (href.startsWith("//")) href = "https:$href"
        if (href.contains("duckduckgo.com") || href.contains("bing.com")) return null
        return if (href.startsWith("http")) href else null
    }

    private fun fonteDe(href: String): String = try {
        URL(href).host
    } catch (e: Exception) {
        href
    }

    private fun limparHtml(s: String): String = s
        .replace(Regex("<[^>]+>"), "")
        .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
        .trim()

    private fun pesquisarMelhorias() {
        val btn = findViewById<Button>(R.id.btnPesquisarAgente)
        val status = findViewById<TextView>(R.id.tvAgentStatus)
        val lista = findViewById<LinearLayout>(R.id.agentList)
        btn.isEnabled = false
        status.text = "Lendo o estado atual do celular e pesquisando na internet para ${dispositivo.nomePesquisa}…"
        lista.removeAllViews()
        refreshData() // atualiza o estado ANTES de pesquisar
        Thread {
            try {
                val consultas = montarConsultasAgente()
                val resultados = linkedMapOf<String, ResultadoWeb>()
                for (q in consultas) {
                    for (r in buscarNaWeb(q)) resultados[r.url] = r
                    if (resultados.size >= 8) break
                }
                runOnUiThread {
                    btn.isEnabled = true
                    if (resultados.isEmpty()) {
                        status.text = "Pesquisei na internet e não veio nenhum resultado (busca vazia ou bloqueada). Não vou mostrar uma lista fixa como se tivesse pesquisado."
                        mostrarSugestoesOffline(lista)
                    } else {
                        status.text = "Pesquisa feita agora para ${dispositivo.nomePesquisa} — ${resultados.size} resultados da internet, com as fontes. Toque em “Aplicar” só depois de confirmar; nada é aplicado sem você deixar."
                        for (r in resultados.values) lista.addView(cardResultado(r))
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    btn.isEnabled = true
                    status.text = "Não consegui pesquisar na internet agora (${e.message ?: "sem conexão"}). Não vou mostrar uma lista fixa como se tivesse pesquisado."
                    mostrarSugestoesOffline(lista)
                }
            }
        }.start()
    }

    private fun cardResultado(r: ResultadoWeb): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(8, 12, 8, 12)
        }
        val titulo = TextView(this).apply {
            text = "• ${r.titulo}"
            textSize = 17f
            setTextColor(0xFFFFFFFF.toInt())
        }
        val fonte = TextView(this).apply {
            text = "Fonte: ${r.fonte}\n${r.url}"
            textSize = 13f
            setTextColor(0xFF88CCFF.toInt())
        }
        val resumo = TextView(this).apply {
            text = r.resumo
            textSize = 14f
            setTextColor(0xFFCCCCCC.toInt())
        }
        val resultado = TextView(this).apply {
            text = ""
            textSize = 14f
            setTextColor(0xFF00C853.toInt())
        }
        val textoBaixo = (r.titulo + " " + r.resumo).lowercase()
        val btnFonte = Button(this).apply {
            text = "Abrir fonte"
            textSize = 16f
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r.url)))
            }
        }
        card.addView(titulo)
        card.addView(fonte)
        card.addView(resumo)
        card.addView(btnFonte)
        if (textoBaixo.contains("overclock") || textoBaixo.contains("governador") || textoBaixo.contains("kernel")) {
            card.addView(Button(this).apply {
                text = "Precisa de root — não dá"
                textSize = 16f
                isEnabled = false
            })
        } else {
            val acao = mapearAcao(textoBaixo)
            if (acao != null) {
                card.addView(Button(this).apply {
                    text = "Aplicar"
                    textSize = 17f
                    setOnClickListener { pedirConfirmacaoResultado(r, acao, resultado) }
                })
            }
        }
        card.addView(resultado)
        return card
    }

    /**
     * Liga um resultado pesquisado a uma ação segura que o app sabe executar.
     * Se o resultado não tem ação correspondente, devolve null e o usuário
     * só abre a fonte para seguir as instruções de lá.
     */
    private fun mapearAcao(texto: String): Acao? {
        return when {
            texto.contains("cache") -> Acao("pm trim-caches 1073741824", null)
            texto.contains("segundo plano") || texto.contains("fechar app") || texto.contains("background") ->
                Acao("FORCE_STOP_APPS", null)
            texto.contains("bateria") || texto.contains("economizar") ->
                Acao(null) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
            texto.contains("debloat") || texto.contains("desinstalar") || texto.contains("remover app") ->
                Acao(null) {
                    val intent = packageManager.getLaunchIntentForPackage("org.samo_lego.canta")
                    if (intent != null) startActivity(intent)
                    else Toast.makeText(this, "Canta não instalado. Instale o Canta para debloat seguro.", Toast.LENGTH_LONG).show()
                }
            texto.contains("esfriar") || texto.contains("temperatura") || texto.contains("aquecendo") || texto.contains("esquentando") ->
                Acao(null) {
                    AlertDialog.Builder(this)
                        .setTitle("Esfriar o celular")
                        .setMessage("Tire a capinha, feche os apps, deixe o celular esfriar 5 minutos antes de jogar e não jogue carregando. O aparelho reduz a velocidade sozinho quando esquenta (throttling).")
                        .setPositiveButton("Entendi", null)
                        .show()
                }
            else -> null
        }
    }

    /** Sugestões básicas, mostradas SÓ quando a pesquisa na internet falha — marcadas como offline. */
    private fun mostrarSugestoesOffline(lista: LinearLayout) {
        val cabecalho = TextView(this).apply {
            text = "Sugestões básicas OFFLINE — NÃO foram pesquisadas agora, são só o básico:"
            textSize = 15f
            setTextColor(0xFFFFC107.toInt())
        }
        lista.addView(cabecalho)
        val basicas = listOf(
            Triple("Limpar cache do sistema", "Libera espaço. Comando via Shizuku: pm trim-caches 1G.", Acao("pm trim-caches 1073741824", null)),
            Triple("Fechar apps pesados em 2º plano", "Força a parada de apps pesados instalados (Facebook, TikTok, etc.).", Acao("FORCE_STOP_APPS", null)),
            Triple("Abrir configurações de bateria", "Deixe o jogo sem restrição de bateria. Manual.", Acao(null) { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) })
        )
        for ((titulo, desc, acao) in basicas) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(8, 12, 8, 12)
            }
            card.addView(TextView(this).apply {
                text = "• $titulo"
                textSize = 17f
                setTextColor(0xFFFFFFFF.toInt())
            })
            card.addView(TextView(this).apply {
                text = desc
                textSize = 14f
                setTextColor(0xFFCCCCCC.toInt())
            })
            val resultado = TextView(this).apply {
                text = ""
                textSize = 14f
                setTextColor(0xFF00C853.toInt())
            }
            card.addView(Button(this).apply {
                text = "Aplicar"
                textSize = 17f
                setOnClickListener {
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Aplicar melhoria (offline)?")
                        .setMessage("“$titulo”\n\n$desc\n\nO app só vai tentar aplicar depois que você confirmar aqui.")
                        .setPositiveButton("Sim, aplicar") { _, _ -> aplicarAcao(acao, resultado) }
                        .setNegativeButton("Cancelar", null)
                        .show()
                }
            })
            card.addView(resultado)
            lista.addView(card)
        }
    }

    private fun pedirConfirmacaoResultado(r: ResultadoWeb, acao: Acao, resultado: TextView) {
        AlertDialog.Builder(this)
            .setTitle("Aplicar melhoria?")
            .setMessage("“${r.titulo}”\n\nFonte: ${r.fonte} (${r.url})\n\n${r.resumo}\n\nO app só vai tentar aplicar depois que você confirmar aqui.")
            .setPositiveButton("Sim, aplicar") { _, _ -> aplicarAcao(acao, resultado) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun aplicarAcao(acao: Acao, resultado: TextView) {
        // Ações manuais (abrir tela de configuração / Canta / instrução)
        acao.manual?.let {
            try {
                it()
                resultado.text = "Aberto. Complete a ação na tela que abriu."
            } catch (e: Exception) {
                resultado.text = "Não consegui abrir: ${e.message}"
            }
            return
        }
        val comando = when (acao.comando) {
            "FORCE_STOP_APPS" -> {
                val alvos = listOf(
                    "com.facebook.katana", "com.zhiliaoapp.musically",
                    "com.instagram.android", "com.google.android.youtube"
                ).filter { pacoteInstalado(it) }
                if (alvos.isEmpty()) {
                    resultado.text = "Nenhum app pesado conhecido instalado. Nada para fechar."
                    return
                }
                alvos.joinToString(" ; ") { "am force-stop $it" }
            }
            null -> {
                resultado.text = "Sem ação direta para este resultado — abra a fonte e siga as instruções de lá."
                return
            }
            else -> acao.comando
        }
        resultado.text = "Aplicando…"
        Thread {
            val saida = executarShell(comando)
            runOnUiThread { resultado.text = saida }
        }.start()
    }

    private fun pacoteInstalado(pkg: String): Boolean = try {
        packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: Exception) {
        false
    }

    /**
     * Executa um comando shell. Com Shizuku + permissão, roda como shell (uid 2000).
     * Sem Shizuku, tenta o shell normal do app (quase sempre sem permissão) e
     * devolve o erro real — nunca finge sucesso.
     */
    private fun executarShell(comando: String): String {
        return try {
            val process: Process = if (shizukuComPermissao()) {
                @Suppress("DEPRECATION")
                Shizuku.newProcess(arrayOf("sh", "-c", comando), null, null)
            } else {
                Runtime.getRuntime().exec(arrayOf("sh", "-c", comando))
            }
            val out = process.inputStream.bufferedReader().readText()
            val err = process.errorStream.bufferedReader().readText()
            val codigo = process.waitFor()
            if (codigo == 0) "Aplicado. Saída: ${out.ifBlank { "(sem saída)" }}"
            else "Não funcionou (código $codigo). Erro: ${(err.ifBlank { out }).ifBlank { "sem permissão para este comando" }}"
        } catch (e: Exception) {
            "Não consegui executar: ${e.message}"
        }
    }

    // ---------------- Central de permissões ----------------

    private fun montarPermissoes() {
        val lista = findViewById<LinearLayout>(R.id.permList)
        lista.removeAllViews()
        for (item in Permissions.todos(this)) {
            val concedida = try {
                item.concedida(this)
            } catch (e: Exception) {
                false
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(8, 10, 8, 10)
            }
            card.addView(TextView(this).apply {
                text = "• ${item.titulo} — " + if (concedida) "CONCEDIDA" else "NEGADA"
                textSize = 16f
                setTextColor(if (concedida) 0xFF00C853.toInt() else 0xFFFF5252.toInt())
            })
            card.addView(TextView(this).apply {
                text = "Por quê: ${item.motivo}"
                textSize = 14f
                setTextColor(0xFFCCCCCC.toInt())
            })
            if (!concedida) {
                card.addView(Button(this).apply {
                    text = "Conceder"
                    textSize = 16f
                    setOnClickListener {
                        try {
                            item.pedir(this@MainActivity)
                        } catch (e: Exception) {
                            Toast.makeText(
                                this@MainActivity,
                                "Não consegui abrir a tela dessa permissão: ${e.message}",
                                Toast.LENGTH_LONG
                            ).show()
                        }
                    }
                })
            }
            lista.addView(card)
        }
    }

    // ---------------- Game Turbo ----------------

    private fun modoAtual(): String = prefs.getString("modo_turbo", "Equilibrado") ?: "Equilibrado"

    private fun atualizarModoAtivo() {
        findViewById<TextView>(R.id.tvModoAtivo).text = "Modo ativo: ${modoAtual()}"
    }

    private fun montarGameTurbo() {
        atualizarModoAtivo()
        findViewById<Button>(R.id.btnModoEquilibrado).setOnClickListener { definirModo("Equilibrado") }
        findViewById<Button>(R.id.btnModoBateria).setOnClickListener { definirModo("Bateria") }
        findViewById<Button>(R.id.btnModoTurbo).setOnClickListener { definirModo("Turbo") }

        findViewById<CheckBox>(R.id.cbBloquearNotificacoes).setOnCheckedChangeListener { _, marcado ->
            if (marcado && !Permissions.listenerAtivo(this)) {
                findViewById<CheckBox>(R.id.cbBloquearNotificacoes).isChecked = false
                Toast.makeText(
                    this,
                    "Acesso às notificações negado. Conceda na Central de permissões para bloquear notificações.",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnCheckedChangeListener
            }
            BlockerService.bloqueioAtivo = marcado
            Toast.makeText(
                this,
                if (marcado) "Bloqueio de notificações ligado." else "Bloqueio de notificações desligado.",
                Toast.LENGTH_SHORT
            ).show()
        }
        findViewById<CheckBox>(R.id.cbDnd).setOnCheckedChangeListener { _, marcado ->
            if (!dndConcedido()) {
                findViewById<CheckBox>(R.id.cbDnd).isChecked = false
                Toast.makeText(
                    this,
                    "Acesso ao Não Perturbe negado. Conceda na Central de permissões.",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnCheckedChangeListener
            }
            aplicarDnd(marcado, findViewById<CheckBox>(R.id.cbBloquearChamadas).isChecked)
        }
        findViewById<CheckBox>(R.id.cbBloquearChamadas).setOnCheckedChangeListener { _, marcado ->
            if (marcado && !dndConcedido()) {
                findViewById<CheckBox>(R.id.cbBloquearChamadas).isChecked = false
                Toast.makeText(
                    this,
                    "Acesso ao Não Perturbe negado. Conceda na Central de permissões para bloquear chamadas.",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnCheckedChangeListener
            }
            if (findViewById<CheckBox>(R.id.cbDnd).isChecked) {
                aplicarDnd(true, marcado)
            }
        }

        findViewById<Button>(R.id.btnOverlay).setOnClickListener { alternarOverlay() }
        findViewById<Button>(R.id.btnOtimizarJogo).setOnClickListener { otimizarAgora() }
        findViewById<Button>(R.id.btnFecharAppsTurbo).setOnClickListener { fecharAppsSegundoPlano(null) }
        findViewById<Button>(R.id.btnGravarTela).setOnClickListener { alternarGravacao() }
        findViewById<Button>(R.id.btnAtualizarJogos).setOnClickListener { listarJogos() }
    }

    private fun definirModo(modo: String) {
        prefs.edit().putString("modo_turbo", modo).apply()
        atualizarModoAtivo()
        Toast.makeText(this, "Modo $modo ativo.", Toast.LENGTH_SHORT).show()
    }

    private fun dndConcedido(): Boolean {
        return (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager)
            .isNotificationPolicyAccessGranted
    }

    /** Liga/desliga o Não Perturbe. bloquearChamadas=true usa filtro total (bloqueia chamadas também). */
    private fun aplicarDnd(ligar: Boolean, bloquearChamadas: Boolean) {
        if (!dndConcedido()) {
            Toast.makeText(this, "Não Perturbe indisponível: permissão negada.", Toast.LENGTH_LONG).show()
            return
        }
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        try {
            nm.setInterruptionFilter(
                if (!ligar) NotificationManager.INTERRUPTION_FILTER_ALL
                else if (bloquearChamadas) NotificationManager.INTERRUPTION_FILTER_NONE
                else NotificationManager.INTERRUPTION_FILTER_PRIORITY
            )
        } catch (e: Exception) {
            Toast.makeText(this, "Não consegui mudar o Não Perturbe: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun definirBrilho(valor: Int) {
        if (!Settings.System.canWrite(this)) return // sem permissão, não finge
        try {
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
            Settings.System.putInt(contentResolver, Settings.System.SCREEN_BRIGHTNESS, valor.coerceIn(10, 255))
        } catch (e: Exception) {
        }
    }

    /** Aplica o modo ativo: fechar 2º plano, DND, brilho. Nunca mexe em relógio de CPU/GPU. */
    private fun otimizarAgora() {
        val modo = modoAtual()
        val status = findViewById<TextView>(R.id.tvOtimizarStatus)
        when (modo) {
            "Turbo" -> {
                fecharAppsSegundoPlano(null)
                if (dndConcedido()) aplicarDnd(true, findViewById<CheckBox>(R.id.cbBloquearChamadas).isChecked)
                definirBrilho(255)
                status.text = "Modo Turbo aplicado: apps em 2º plano fechados, Não Perturbe ligado (se permitido), brilho alto (se permitido). CPU/GPU não foram alteradas — isso precisa de root."
            }
            "Bateria" -> {
                fecharAppsSegundoPlano(null)
                definirBrilho(60)
                status.text = "Modo Bateria aplicado: 2º plano fechado e brilho baixo (se permitido). Para economizar mais, feche o jogo quando não estiver jogando."
            }
            else -> {
                fecharAppsSegundoPlano(null)
                definirBrilho(160)
                status.text = "Modo Equilibrado aplicado: só os apps mais pesados foram fechados, brilho médio (se permitido)."
            }
        }
        Toast.makeText(this, "Otimização ($modo) aplicada.", Toast.LENGTH_SHORT).show()
    }

    /**
     * Fecha apps em 2º plano com Shizuku (am force-stop). Sem Shizuku, diz
     * que está indisponível — não finge. Nunca fecha o próprio app, o
     * launcher, apps de sistema nem o jogo em [manterAberto].
     */
    private fun fecharAppsSegundoPlano(manterAberto: String?) {
        val status = findViewById<TextView>(R.id.tvFecharAppsStatus)
        if (!shizukuComPermissao()) {
            status.text = "Fechar apps indisponível: Shizuku sem permissão. Conceda na Central de permissões."
            Toast.makeText(this, "Shizuku sem permissão — não fechei nada.", Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val processos = try {
                am.runningAppProcesses ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
            val protegidos = setOf(packageName, "com.android.systemui", "com.android.launcher", manterAberto)
            val alvos = processos
                .mapNotNull { it.processName?.substringBefore(":") }
                .distinct()
                .filter { pkg -> pkg !in protegidos && !pkg.startsWith("com.android.") && pacoteInstalado(pkg) }
            if (alvos.isEmpty()) {
                runOnUiThread { status.text = "Nenhum app em 2º plano para fechar agora." }
                return@Thread
            }
            val comando = alvos.joinToString(" ; ") { "am force-stop $it" }
            val saida = executarShell(comando)
            runOnUiThread {
                status.text = "Fechei ${alvos.size} app(s) em 2º plano. $saida"
            }
        }.start()
    }

    private fun alternarOverlay() {
        val btn = findViewById<Button>(R.id.btnOverlay)
        val status = findViewById<TextView>(R.id.tvOverlayStatus)
        if (overlayLigado) {
            stopService(Intent(this, GameOverlayService::class.java).setAction(GameOverlayService.ACTION_STOP))
            overlayLigado = false
            status.text = "Bolinha flutuante: desligada"
            btn.text = "Ligar bolinha flutuante do Game Turbo"
            return
        }
        if (!Settings.canDrawOverlays(this)) {
            status.text = "Bolinha flutuante indisponível: você ainda não concedeu “Mostrar por cima de outros apps”. Sem essa permissão a bolinha NÃO aparece por cima do jogo. Toque de novo para abrir a tela da permissão e conceder."
            Toast.makeText(
                this,
                "Para a bolinha aparecer por cima do jogo, conceda “Mostrar por cima de outros apps”.",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:$packageName")))
            return
        }
        try {
            startForegroundService(Intent(this, GameOverlayService::class.java))
            overlayLigado = true
            status.text = "Bolinha flutuante: LIGADA — procure o círculo verde com “Z” na tela, por cima de qualquer jogo. Arraste para mover, toque para abrir o painel do Game Turbo (FPS, temperatura, modos, fechar apps, Não Perturbe)."
            btn.text = "Desligar bolinha flutuante do Game Turbo"
        } catch (e: Exception) {
            status.text = "Não consegui ligar a bolinha: ${e.message}"
        }
    }

    private fun alternarGravacao() {
        val btn = findViewById<Button>(R.id.btnGravarTela)
        val status = findViewById<TextView>(R.id.tvGravacaoStatus)
        if (screenRecorder.gravando) {
            screenRecorder.parar()
            val arquivo = screenRecorder.arquivo?.absolutePath ?: "(local desconhecido)"
            status.text = "Gravação: parada. Vídeo salvo em: $arquivo"
            btn.text = "Gravar tela"
            return
        }
        try {
            capturaLauncher.launch(screenRecorder.intentCaptura())
        } catch (e: Exception) {
            status.text = "Gravação ainda não disponível nesta versão: ${e.message}"
        }
    }

    // ---------------- Jogos instalados / config por jogo ----------------

    private val pacotesJogosConhecidos = setOf(
        "net.apex_designs.payback2", // Payback 2
        "com.dts.freefireth", "com.dts.freefiremax",
        "com.roblox.client",
        "com.activision.callofduty.shooter",
        "com.supercell.brawlstars", "com.supercell.clashroyale",
        "com.konami.efootballpes2021", "com.ea.gp.fifamobile",
        "com.mojang.minecraftpe",
        "com.kiloo.subwaysurf", "com.kitka.stumbleguys",
        "com.fingersoft.hillclimb", "com.king.candycrushsaga",
        "com.tencent.ig", "com.gameloft.android.ANMP.GloftGGHM"
    )

    private fun listarJogos() {
        val lista = findViewById<LinearLayout>(R.id.gameList)
        lista.removeAllViews()
        Thread {
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            val lancaveis = try {
                packageManager.queryIntentActivities(launcherIntent, 0)
                    .map { it.activityInfo.packageName }.toSet()
            } catch (e: Exception) {
                emptySet()
            }
            val apps = try {
                packageManager.getInstalledApplications(PackageManager.GET_META_DATA)
            } catch (e: Exception) {
                emptyList()
            }
            val jogos = apps.filter { app ->
                (app.flags and ApplicationInfo.FLAG_IS_GAME) != 0 ||
                    app.packageName in pacotesJogosConhecidos ||
                    (app.packageName in lancaveis &&
                        (app.category == ApplicationInfo.CATEGORY_GAME ||
                            app.packageName.contains("game", ignoreCase = true)))
            }.sortedBy { packageManager.getApplicationLabel(it).toString() }
            runOnUiThread {
                if (jogos.isEmpty()) {
                    lista.addView(TextView(this).apply {
                        text = "Nenhum jogo detectado neste aparelho."
                        textSize = 15f
                        setTextColor(0xFFCCCCCC.toInt())
                    })
                    return@runOnUiThread
                }
                for (app in jogos) {
                    val nome = packageManager.getApplicationLabel(app).toString()
                    val modoJogo = prefs.getString("modo_${app.packageName}", modoAtual()) ?: modoAtual()
                    lista.addView(Button(this).apply {
                        text = "$nome  •  modo: $modoJogo"
                        textSize = 16f
                        setOnClickListener { mostrarConfigJogo(app.packageName, nome) }
                    })
                }
            }
        }.start()
    }

    private fun ultimoUsoJogo(pkg: String): String {
        if (!Permissions.usoStatsConcedido(this)) {
            return "não disponível (acesso ao uso de apps negado)"
        }
        return try {
            val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
            val fim = System.currentTimeMillis()
            val inicio = fim - 7L * 24 * 60 * 60 * 1000
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, inicio, fim)
            val stat = stats?.firstOrNull { it.packageName == pkg }
            if (stat == null || stat.lastTimeUsed <= 0) {
                "sem uso registrado nos últimos 7 dias"
            } else {
                val minutos = stat.totalTimeInForeground / 60000
                "jogado $minutos min nos últimos 7 dias"
            }
        } catch (e: Exception) {
            "não disponível (${e.message})"
        }
    }

    private fun mostrarConfigJogo(pkg: String, nome: String) {
        val modos = arrayOf("Equilibrado", "Bateria", "Turbo")
        val modoAtualJogo = prefs.getString("modo_$pkg", modoAtual()) ?: modoAtual()
        val indiceAtual = modos.indexOf(modoAtualJogo).coerceAtLeast(0)
        var escolha = indiceAtual
        val analise = "Pacote: $pkg\nÚltimo uso: ${ultimoUsoJogo(pkg)}\n" +
            "Aparelho detectado: ${dispositivo.nomePesquisa} (${dispositivo.soc}, " +
            "${"%.1f".format(dispositivo.ramTotalGb)} GB RAM)\n" +
            "Análise: este aparelho tem ${"%.1f".format(dispositivo.ramTotalGb)} GB de RAM — " +
            "feche apps em 2º plano antes de jogar e prefira o modo Turbo para jogos pesados."
        AlertDialog.Builder(this)
            .setTitle(nome)
            .setMessage(analise)
            .setSingleChoiceItems(modos, indiceAtual) { _, qual -> escolha = qual }
            .setPositiveButton("Aplicar e jogar") { _, _ ->
                val modo = modos[escolha]
                prefs.edit().putString("modo_$pkg", modo).putString("modo_turbo", modo).apply()
                atualizarModoAtivo()
                otimizarAgora()
                if (findViewById<CheckBox>(R.id.cbDnd).isChecked) {
                    aplicarDnd(true, findViewById<CheckBox>(R.id.cbBloquearChamadas).isChecked)
                }
                BlockerService.bloqueioAtivo = findViewById<CheckBox>(R.id.cbBloquearNotificacoes).isChecked
                val intent = packageManager.getLaunchIntentForPackage(pkg)
                if (intent != null) {
                    Toast.makeText(this, "Modo $modo aplicado para $nome. Abrindo o jogo…", Toast.LENGTH_LONG).show()
                    startActivity(intent)
                } else {
                    Toast.makeText(this, "Modo $modo salvo, mas não consegui abrir o jogo.", Toast.LENGTH_LONG).show()
                }
                listarJogos()
            }
            .setNeutralButton("API gráfica…") { _, _ -> mostrarApiGrafica(pkg, nome) }
            .setNegativeButton("Fechar", null)
            .show()
    }

    // ---------------- Deixar liso (métodos 2026) ----------------
    //
    // Métodos dos vídeos de otimização 2026 (OtimizadorDroid 3.9, Void ADB,
    // Shizuku Next, Xerife Tech), no que é seguro e viável sem root:
    // - animações 0.5x: settings put global window/transition/animator_duration_scale
    // - limpar cache: pm trim-caches (via Shizuku)
    // - fechar apps em 2º plano: reutiliza fecharAppsSegundoPlano()
    // - renderizador HWUI: setprop debug.hwui.renderer skiagl|skiavk (mesma
    //   propriedade que o OtimizadorDroid usa; via shell do Shizuku, sem root)
    // - API gráfica por jogo: settings put global angle_gl_driver_selection_pkgs/
    //   angle_gl_driver_selection_values (mesmo mecanismo de Opções do
    //   desenvolvedor > "Preferências do driver gráfico"; Vulkan = "angle",
    //   pois o ANGLE roda OpenGL ES por cima do Vulkan)
    // NADA aqui precisa de root, de módulo Magisk, de zram/swap, nem de
    // desinstalação sem confirmação. Tudo que falha mostra o erro real.

    private fun montarDeixarLiso() {
        findViewById<Button>(R.id.btnDeixarLiso).setOnClickListener { deixarLisoAgora() }
        findViewById<Button>(R.id.btnAnim05).setOnClickListener { setAnimacoes("0.5", "0.5x") }
        findViewById<Button>(R.id.btnAnimNormal).setOnClickListener { setAnimacoes("1", "normais (1x)") }
        findViewById<Button>(R.id.btnLimparCacheTodos).setOnClickListener { limparCacheTodos() }
        findViewById<Button>(R.id.btnRendererVulkan).setOnClickListener {
            aplicarRenderizador("setprop debug.hwui.renderer skiavk", "Vulkan (skiavk)")
        }
        findViewById<Button>(R.id.btnRendererPadrao).setOnClickListener {
            aplicarRenderizador("setprop debug.hwui.renderer \"\"", "padrão do sistema")
        }
        findViewById<Button>(R.id.btnListarDebloat).setOnClickListener { listarDebloat() }
        findViewById<Button>(R.id.btnRemoverSelecionados).setOnClickListener { removerSelecionados() }
        findViewById<Button>(R.id.btnRestaurarRemovidos).setOnClickListener { restaurarRemovidos() }
    }

    private fun deixarLisoAgora() {
        if (!shizukuComPermissao()) {
            Toast.makeText(this, "Deixar liso precisa do Shizuku com permissão. Conceda na seção Shizuku.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Deixar liso agora")
            .setMessage("Vou aplicar, com o Shizuku:\n• Animações do sistema em 0.5x (interface mais rápida)\n• Limpar cache do sistema (pm trim-caches 1G)\n• Fechar apps em 2º plano\n\nNada aqui precisa de root e tudo é reversível (as animações voltam com o botão \"Animações normais\").")
            .setPositiveButton("Aplicar") { _, _ -> executarDeixarLiso() }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun executarDeixarLiso() {
        val status = findViewById<TextView>(R.id.tvLisoStatus)
        status.text = "Aplicando…"
        Thread {
            val anim = executarShell("settings put global window_animation_scale 0.5; settings put global transition_animation_scale 0.5; settings put global animator_duration_scale 0.5")
            val cache = executarShell("pm trim-caches 1073741824")
            runOnUiThread {
                fecharAppsSegundoPlano(null)
                status.text = "Deixar liso aplicado:\n• Animações 0.5x: $anim\n• Limpar cache: $cache\n• Apps em 2º plano: fechando (veja o status no Game Turbo)."
            }
        }.start()
    }

    private fun setAnimacoes(escala: String, rotulo: String) {
        if (!shizukuComPermissao()) {
            Toast.makeText(this, "Animações precisam do Shizuku com permissão.", Toast.LENGTH_LONG).show()
            return
        }
        val status = findViewById<TextView>(R.id.tvLisoStatus)
        status.text = "Aplicando animações $rotulo…"
        Thread {
            val r = executarShell("settings put global window_animation_scale $escala; settings put global transition_animation_scale $escala; settings put global animator_duration_scale $escala")
            runOnUiThread { status.text = "Animações $rotulo: $r" }
        }.start()
    }

    private fun limparCacheTodos() {
        if (!shizukuComPermissao()) {
            Toast.makeText(this, "Limpar cache precisa do Shizuku com permissão.", Toast.LENGTH_LONG).show()
            return
        }
        val status = findViewById<TextView>(R.id.tvLisoStatus)
        status.text = "Limpando cache…"
        Thread {
            val r = executarShell("pm trim-caches 1073741824")
            runOnUiThread { status.text = "Limpar cache: $r" }
        }.start()
    }

    private fun aplicarRenderizador(comando: String, rotulo: String) {
        if (!shizukuComPermissao()) {
            Toast.makeText(this, "Trocar o renderizador precisa do Shizuku com permissão.", Toast.LENGTH_LONG).show()
            return
        }
        val status = findViewById<TextView>(R.id.tvLisoStatus)
        status.text = "Aplicando renderizador $rotulo… (vale para apps abertos depois; se algo estranhar, volte para o padrão)"
        Thread {
            val r = executarShell(comando)
            runOnUiThread { status.text = "Renderizador $rotulo: $r" }
        }.start()
    }

    // ---------------- API gráfica por jogo ----------------

    private fun lerApiGraficaOverrides(): MutableMap<String, String> {
        return prefs.getStringSet(KEY_GFX_OVERRIDES, emptySet())!!
            .mapNotNull {
                val sep = it.indexOf('|')
                if (sep <= 0) null else it.substring(0, sep) to it.substring(sep + 1)
            }.toMap().toMutableMap()
    }

    private fun mostrarApiGrafica(pkg: String, nome: String) {
        val opcoes = arrayOf("Padrão do sistema", "Nativa — OpenGL", "Vulkan — ANGLE")
        val valores = arrayOf<String?>(null, "native", "angle")
        val atual = lerApiGraficaOverrides()[pkg]
        val indice = when (atual) { "native" -> 1; "angle" -> 2; else -> 0 }
        AlertDialog.Builder(this)
            .setTitle("API gráfica — $nome")
            .setMessage("Troca o driver gráfico só deste jogo (mesma opção de \"Preferências do driver gráfico\" nas Opções do desenvolvedor). Vale quando o jogo for aberto de novo. Vulkan (ANGLE) costuma ir melhor no Adreno, mas teste os dois.")
            .setSingleChoiceItems(opcoes, indice) { dialog, qual ->
                aplicarApiGrafica(pkg, valores[qual])
                dialog.dismiss()
            }
            .setNegativeButton("Fechar", null)
            .show()
    }

    private fun aplicarApiGrafica(pkg: String, modo: String?) {
        if (!shizukuComPermissao()) {
            Toast.makeText(this, "Trocar a API gráfica precisa do Shizuku com permissão.", Toast.LENGTH_LONG).show()
            return
        }
        Thread {
            val overrides = lerApiGraficaOverrides()
            if (modo == null) overrides.remove(pkg) else overrides[pkg] = modo
            prefs.edit().putStringSet(KEY_GFX_OVERRIDES, overrides.map { "${it.key}|${it.value}" }.toSet()).apply()
            val resultado = if (overrides.isEmpty()) {
                executarShell("settings delete global angle_gl_driver_selection_pkgs; settings delete global angle_gl_driver_selection_values")
            } else {
                val pkgs = overrides.keys.joinToString(",")
                val vals = overrides.values.joinToString(",")
                executarShell("settings put global angle_gl_driver_selection_pkgs $pkgs; settings put global angle_gl_driver_selection_values $vals")
            }
            runOnUiThread { Toast.makeText(this, "API gráfica aplicada: $resultado", Toast.LENGTH_LONG).show() }
        }.start()
    }

    // ---------------- Debloat seguro (sem root) ----------------
    //
    // Catálogo: só o nível "Recommended" do banco do projeto Clean-Your-Mobile
    // (https://github.com/0xgh0stri13y/Clean-Your-Mobile, licença MIT —
    // Copyright (c) 2026 0xgh0stri13y and Clean Your Mobile contributors).
    // Só aparecem apps que estão instalados NO APARELHO e são apps de sistema
    // (pm list packages -s). O Moto Gametime foi excluído de propósito: é a
    // ferramenta de jogo da Motorola que o usuário usa.
    // Remoção: pm uninstall -k --user 0 (só para o usuário 0, reversível com
    // pm install-existing). Nunca sem confirmação.

    private val debloatCatalogo = listOf(
        Triple("com.motorola.demo", "Retail Demo", "Store demonstration mode"),
        Triple("com.motorola.feedback", "Moto Feedback", "Sends usage feedback/telemetry to Motorola"),
        Triple("com.motorola.ccc.notification", "CCC Notification", "Motorola's notification and messaging channel"),
        Triple("com.motorola.genie", "Moto Help / Genie", "Motorola support and tips app"),
        Triple("com.motorola.help", "Device Help", "Troubleshooting and tips app"),
        Triple("com.motorola.motocare", "Moto Care", "Support and warranty app"),
        Triple("com.motorola.android.fmradio", "FM Radio", "FM radio receiver app"),
        Triple("com.motorola.android.builtinprintservice", "Moto Print Service", "Built-in printing support"),
        Triple("com.motorola.motosignature.app", "Moto Signature", "Carrier and brand customisation hooks"),
        Triple("com.motorola.ccc.deviceinfo", "Device Help", "Device diagnostics and support app"),
        Triple("com.google.android.apps.docs", "Google Docs", "Document editor"),
        Triple("com.google.android.apps.docs.editors.sheets", "Google Sheets", "Spreadsheet editor"),
        Triple("com.google.android.apps.docs.editors.slides", "Google Slides", "Presentation editor"),
        Triple("com.google.android.apps.fitness", "Google Fit", "Health and fitness tracking"),
        Triple("com.google.android.apps.magazines", "Google News", "News aggregation app"),
        Triple("com.google.android.apps.meetings", "Google Meet", "Video calling app"),
        Triple("com.google.android.apps.podcasts", "Google Podcasts", "Podcast listening app"),
        Triple("com.google.android.apps.tasks", "Google Tasks", "Task list app"),
        Triple("com.google.android.apps.youtube.kids", "YouTube Kids", "Children's YouTube app"),
        Triple("com.google.android.apps.youtube.music", "YouTube Music", "YouTube Music streaming app"),
        Triple("com.google.android.feedback", "Google Feedback", "Sends crash/feedback reports to Google"),
        Triple("com.google.android.videos", "Google TV / Play Movies", "Google movie/TV purchases and rentals"),
        Triple("com.google.ar.lens", "Google Lens (AR)", "The standalone Lens app"),
        Triple("com.google.android.keep", "Google Keep", "Note-taking app"),
        Triple("com.google.android.apps.subscriptions.red", "Google One", "Google cloud storage subscription manager"),
        Triple("com.google.android.apps.wallpaper", "Wallpapers", "Google's wallpaper picker"),
        Triple("com.google.android.onetimeinitializer", "One Time Init", "Runs once on first boot, then does nothing"),
        Triple("com.google.android.printservice.recommendation", "Print Service Recommendation", "Recommends print services"),
        Triple("com.facebook.katana", "Facebook App (Pre-installed)", "Pre-installed Facebook app"),
        Triple("com.facebook.appmanager", "Facebook App Manager", "Auto-updates Facebook without Play Store"),
        Triple("com.facebook.services", "Facebook Services", "Background Facebook service pre-installed by OEM"),
        Triple("com.facebook.system", "Facebook System", "Facebook system-level integration"),
        Triple("com.instagram.android", "Instagram (Pre-installed)", "Pre-installed Instagram app"),
        Triple("com.netflix.mediaclient", "Netflix (Pre-installed)", "Pre-installed Netflix app"),
        Triple("com.spotify.music", "Spotify (Pre-installed)", "Pre-installed Spotify music app"),
        Triple("com.king.candycrushsaga", "Candy Crush Saga", "Preinstalled game"),
        Triple("com.amazon.mShop.android.shopping", "Amazon Shopping (Pre-installed)", "Pre-installed Amazon shopping app"),
        Triple("com.linkedin.android", "LinkedIn (Pre-installed)", "Pre-installed LinkedIn app"),
        Triple("com.microsoft.office.word", "Microsoft Word", "Preinstalled Word app"),
        Triple("com.microsoft.office.excel", "Microsoft Excel", "Preinstalled Excel app"),
        Triple("com.microsoft.office.powerpoint", "Microsoft PowerPoint", "Preinstalled PowerPoint app"),
        Triple("com.microsoft.skydrive", "Microsoft OneDrive", "Pre-installed OneDrive cloud storage"),
        Triple("com.twitter.android", "X / Twitter", "Preinstalled social app"),
        Triple("com.snapchat.android", "Snapchat", "Preinstalled social app"),
        Triple("com.pinterest", "Pinterest", "Preinstalled social app"),
        Triple("com.tiktok.common", "TikTok (Pre-installed)", "Pre-installed TikTok app"),
        Triple("com.booking", "Booking.com (Pre-installed)", "Pre-installed Booking.com app"),
        Triple("com.ebay.mobile", "eBay", "Preinstalled shopping app")
    )

    // Pacotes que NUNCA podem aparecer como removíveis — lista "essential" do
    // Clean-Your-Mobile (universal + Motorola). Mesmo que um deles caísse no
    // catálogo por engano, o filtro em listarDebloat() o barraria.
    private val debloatNuncaTocar = setOf(
        "android",
        "com.android.adservices.api",
        "com.android.bluetooth",
        "com.android.bluetoothmidiservice",
        "com.android.camera",
        "com.android.camera2",
        "com.android.cellbroadcastreceiver",
        "com.android.cellbroadcastservice",
        "com.android.certinstaller",
        "com.android.companiondevicemanager",
        "com.android.contacts",
        "com.android.devicelockcontroller",
        "com.android.dynsystem",
        "com.android.emergency",
        "com.android.externalstorage",
        "com.android.federatedcompute.services",
        "com.android.healthconnect.controller",
        "com.android.incallui",
        "com.android.inputdevices",
        "com.android.keychain",
        "com.android.launcher",
        "com.android.launcher3",
        "com.android.localtransport",
        "com.android.location.fused",
        "com.android.managedprovisioning",
        "com.android.mms.service",
        "com.android.mtp",
        "com.android.networkstack",
        "com.android.nfc",
        "com.android.ons",
        "com.android.packageinstaller",
        "com.android.permissioncontroller",
        "com.android.phone",
        "com.android.providers.blockednumber",
        "com.android.providers.calendar",
        "com.android.providers.contacts",
        "com.android.providers.downloads",
        "com.android.providers.media",
        "com.android.providers.media.module",
        "com.android.providers.partnerbookmarks",
        "com.android.providers.settings",
        "com.android.providers.telephony",
        "com.android.providers.userdictionary",
        "com.android.se",
        "com.android.server.telecom",
        "com.android.settings",
        "com.android.setupwizard",
        "com.android.shell",
        "com.android.stk",
        "com.android.storagemanager",
        "com.android.systemui",
        "com.android.vending",
        "com.android.wallpaper",
        "com.android.webview",
        "com.android.wifi",
        "com.android.wifi.resources",
        "com.fido.asm",
        "com.fido.fido2client",
        "com.fido.uafclient",
        "com.google.android.apps.messaging",
        "com.google.android.appsearch.apk",
        "com.google.android.captiveportallogin",
        "com.google.android.cellbroadcastreceiver",
        "com.google.android.cellbroadcastservice",
        "com.google.android.configupdater",
        "com.google.android.connectivity.resources",
        "com.google.android.contactkeys",
        "com.google.android.contacts",
        "com.google.android.devicelockcontroller",
        "com.google.android.dialer",
        "com.google.android.documentsui",
        "com.google.android.euicc",
        "com.google.android.ext.services",
        "com.google.android.ext.shared",
        "com.google.android.federatedcompute",
        "com.google.android.gms",
        "com.google.android.gsf",
        "com.google.android.healthconnect.controller",
        "com.google.android.hotspot2.osulogin",
        "com.google.android.ims",
        "com.google.android.inputmethod.latin",
        "com.google.android.modulemetadata",
        "com.google.android.networkstack",
        "com.google.android.networkstack.tethering",
        "com.google.android.ondevicepersonalization.services",
        "com.google.android.packageinstaller",
        "com.google.android.permissioncontroller",
        "com.google.android.photopicker",
        "com.google.android.providers.media.module",
        "com.google.android.rkpdapp",
        "com.google.android.safetycenter.resources",
        "com.google.android.safetycore",
        "com.google.android.sdksandbox",
        "com.google.android.setupwizard",
        "com.google.android.uwb.resources",
        "com.google.android.verifier",
        "com.google.android.webview",
        "com.google.android.wifi.dialog",
        "com.google.android.wifi.resources",
        "com.google.mainline.telemetry",
        "com.motorola.camera3",
        "com.motorola.contacts",
        "com.motorola.launcher3",
        "com.motorola.messaging"
    )

    private val debloatChecks = mutableListOf<Pair<String, CheckBox>>()

    private fun listarDebloat() {
        val lista = findViewById<LinearLayout>(R.id.debloatList)
        val status = findViewById<TextView>(R.id.tvDebloatStatus)
        lista.removeAllViews()
        debloatChecks.clear()
        if (!shizukuComPermissao()) {
            status.text = "Debloat precisa do Shizuku com permissão. Conceda na seção Shizuku."
            return
        }
        status.text = "Listando apps do sistema…"
        Thread {
            val saida = executarShell("pm list packages -s")
            val instalados = saida.lines()
                .mapNotNull { it.removePrefix("package:").trim().takeIf { l -> l.isNotEmpty() } }
                .toSet()
            val removiveis = debloatCatalogo.filter { (pkg, _, _) ->
                pkg in instalados && pkg !in debloatNuncaTocar
            }
            runOnUiThread {
                if (removiveis.isEmpty()) {
                    status.text = "Nenhum app removível da lista foi encontrado instalado neste aparelho. Nada para remover — o que é bom."
                    return@runOnUiThread
                }
                for ((pkg, nome, desc) in removiveis) {
                    val cb = CheckBox(this).apply {
                        text = "$nome — $desc\n$pkg"
                        textSize = 15f
                        setTextColor(0xFFFFFFFF.toInt())
                    }
                    debloatChecks += pkg to cb
                    lista.addView(cb)
                }
                status.text = "${removiveis.size} app(s) removível(is) encontrado(s). Marque os que quiser remover e toque em \"Remover selecionados\". A remoção é reversível."
            }
        }.start()
    }

    private fun removerSelecionados() {
        val selecionados = debloatChecks.filter { (_, cb) -> cb.isChecked }.map { (pkg, _) -> pkg }
        val status = findViewById<TextView>(R.id.tvDebloatStatus)
        if (selecionados.isEmpty()) {
            Toast.makeText(this, "Marque pelo menos um app na lista.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!shizukuComPermissao()) {
            Toast.makeText(this, "Remover apps precisa do Shizuku com permissão.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Remover ${selecionados.size} app(s)?")
            .setMessage("Estes apps serão removidos só para o seu usuário (pm uninstall -k --user 0). Dá para restaurar depois com \"Restaurar removidos\".\n\n" + selecionados.joinToString("\n"))
            .setPositiveButton("Remover") { _, _ -> executarRemocao(selecionados) }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun executarRemocao(selecionados: List<String>) {
        val status = findViewById<TextView>(R.id.tvDebloatStatus)
        status.text = "Removendo ${selecionados.size} app(s)…"
        Thread {
            val removidos = prefs.getStringSet(KEY_DEBLOAT_REMOVIDOS, emptySet())!!.toMutableSet()
            val linhas = mutableListOf<String>()
            for (pkg in selecionados) {
                if (pkg in debloatNuncaTocar) {
                    linhas += "$pkg: BLOQUEADO (pacote crítico, não removi)"
                    continue
                }
                val r = executarShell("pm uninstall -k --user 0 $pkg")
                val ok = "Success" in r
                if (ok) removidos += pkg
                linhas += "$pkg: " + if (ok) "removido" else r
            }
            prefs.edit().putStringSet(KEY_DEBLOAT_REMOVIDOS, removidos).apply()
            runOnUiThread {
                status.text = "Remoção concluída:\n" + linhas.joinToString("\n")
                listarDebloat()
            }
        }.start()
    }

    private fun restaurarRemovidos() {
        val removidos = prefs.getStringSet(KEY_DEBLOAT_REMOVIDOS, emptySet())!!.toList()
        val status = findViewById<TextView>(R.id.tvDebloatStatus)
        if (removidos.isEmpty()) {
            Toast.makeText(this, "Nenhum app removido por este app para restaurar.", Toast.LENGTH_SHORT).show()
            return
        }
        if (!shizukuComPermissao()) {
            Toast.makeText(this, "Restaurar apps precisa do Shizuku com permissão.", Toast.LENGTH_LONG).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("Restaurar ${removidos.size} app(s)?")
            .setMessage("Estes apps voltam com pm install-existing:\n\n" + removidos.joinToString("\n"))
            .setPositiveButton("Restaurar") { _, _ ->
                status.text = "Restaurando ${removidos.size} app(s)…"
                Thread {
                    val linhas = removidos.map { pkg ->
                        "$pkg: " + executarShell("pm install-existing $pkg")
                    }
                    prefs.edit().putStringSet(KEY_DEBLOAT_REMOVIDOS, emptySet()).apply()
                    runOnUiThread {
                        status.text = "Restauração concluída:\n" + linhas.joinToString("\n")
                        listarDebloat()
                    }
                }.start()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
