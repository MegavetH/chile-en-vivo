package cl.camaras.envivo

import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {

    companion object {
        /** Origen con el que se carga el reproductor de YouTube (YouTube exige un Referer válido). */
        private const val ORIGEN = "https://cl.camaras.envivo/"
        private const val ESPERA_ARRANQUE_MS = 35_000L

        private val OPCIONES_SEGUNDOS = intArrayOf(30, 60, 120, 180, 300, 600, 900, 1800, 3600)
        private val OPCIONES_CALIDAD = arrayOf("auto", "1080", "720", "480")
        private val NOMBRES_CALIDAD = arrayOf(
            "Automática (la mejor posible)", "Alta · 1080p", "Media · 720p", "Baja · 480p (ahorra internet)"
        )

        /** Radios por defecto, si la lista no trae ninguna. */
        private val RADIOS_POR_DEFECTO = listOf(
            Radio("Concierto (Chile)", "https://playerservices.streamtheworld.com/api/livestream-redirect/CONCIERTOAAC_SC"),
            Radio("Futuro (Chile)", "https://playerservices.streamtheworld.com/api/livestream-redirect/FUTUROAAC_SC"),
            Radio("SomaFM Groove Salad (relajada)", "https://ice1.somafm.com/groovesalad-128-mp3"),
            Radio("SomaFM Drone Zone (ambiental)", "https://ice1.somafm.com/dronezone-128-mp3")
        )

        fun textoIntervalo(seg: Int): String = when {
            seg < 60 -> "$seg segundos"
            seg == 60 -> "1 minuto"
            seg < 3600 -> "${seg / 60} minutos"
            else -> "1 hora"
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var web: WebView
    private lateinit var txtNombre: TextView
    private lateinit var txtRegion: TextView
    private lateinit var txtEstado: TextView
    private val prefs by lazy { getSharedPreferences("ajustes", Context.MODE_PRIVATE) }

    private var camaras: List<Camara> = emptyList()
    private var radios: List<Radio> = RADIOS_POR_DEFECTO
    private var indiceCamara = 0
    private var indiceFuente = 0
    private var generacion = 0
    private var reproduciendo = false
    private var fallosSeguidos = 0
    private var avisoHasta = 0L
    private var radio: ExoPlayer? = null

    private val plantillaReproductor by lazy {
        assets.open("player.html").bufferedReader().use { it.readText() }
    }

    private var segundosRotacion: Int
        get() = prefs.getInt("segundos", prefs.getInt("minutos", 5) * 60)
        set(v) { prefs.edit().putInt("segundos", v).apply() }

    private var calidad: String
        get() = prefs.getString("calidad", "auto") ?: "auto"
        set(v) { prefs.edit().putString("calidad", v).apply() }

    /** URL de la radio elegida, o vacío si la música está apagada. */
    private var urlRadio: String
        get() = prefs.getString("radio", "") ?: ""
        set(v) { prefs.edit().putString("radio", v).apply() }

    // ---------------------------------------------------------------- ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        construirInterfaz()
        pantallaCompleta()

        aplicarLista(cargarListaLocal())
        if (camaras.isEmpty()) {
            mostrarEstado("No hay cámaras en la lista")
        } else {
            indiceCamara = prefs.getInt("ultima", 0).coerceIn(0, camaras.size - 1)
            mostrarCamara()
        }
        actualizarListaRemota()
    }

    override fun onStart() {
        super.onStart()
        if (urlRadio.isNotEmpty()) iniciarRadio()
    }

    override fun onStop() {
        detenerRadio()
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        pantallaCompleta()
        web.onResume()
    }

    override fun onPause() {
        web.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        detenerRadio()
        web.destroy()
        super.onDestroy()
    }

    // ---------------------------------------------------------------- interfaz

    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)

    @SuppressLint("SetJavaScriptEnabled")
    private fun construirInterfaz() {
        val raiz = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }

        web = WebView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFocusable = false
            isFocusableInTouchMode = false
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mediaPlaybackRequiresUserGesture = false
            addJavascriptInterface(Puente(), "Android")
            webChromeClient = WebChromeClient()
            webViewClient = WebViewClient()
        }
        raiz.addView(web, FrameLayout.LayoutParams(-1, -1))

        val caja = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(14f).toInt()
            setPadding(pad + 6, pad, pad + 6, pad)
            background = GradientDrawable().apply {
                setColor(Color.argb(120, 0, 0, 0))
                cornerRadius = dp(10f)
            }
        }
        txtNombre = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        txtRegion = TextView(this).apply {
            setTextColor(Color.argb(220, 255, 255, 255))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
        }
        caja.addView(txtNombre)
        caja.addView(txtRegion)
        raiz.addView(caja, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply {
            val m = dp(28f).toInt(); setMargins(m, m, m, m)
        })

        txtEstado = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setShadowLayer(4f, 0f, 1f, Color.BLACK)
            val pad = dp(8f).toInt()
            setPadding(pad * 2, pad, pad * 2, pad)
            background = GradientDrawable().apply {
                setColor(Color.argb(120, 0, 0, 0))
                cornerRadius = dp(8f)
            }
            visibility = View.GONE
        }
        raiz.addView(txtEstado, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
            val m = dp(24f).toInt(); setMargins(m, m, m, m)
        })

        setContentView(raiz)
    }

    @Suppress("DEPRECATION")
    private fun pantallaCompleta() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION)
    }

    private fun mostrarEstado(texto: String?) {
        if (texto.isNullOrEmpty()) {
            txtEstado.visibility = View.GONE
        } else {
            txtEstado.text = texto
            txtEstado.visibility = View.VISIBLE
        }
    }

    /** Mensaje temporal (por ejemplo, por qué se saltó una cámara). */
    private fun mostrarAviso(texto: String) {
        avisoHasta = System.currentTimeMillis() + 7000
        mostrarEstado(texto)
        handler.removeCallbacks(limpiarAviso)
        handler.postDelayed(limpiarAviso, 7000)
    }

    private val limpiarAviso = Runnable { mostrarEstado(if (reproduciendo) null else "Conectando…") }

    // ---------------------------------------------------------------- control remoto

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val propias = setOf(
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_PREVIOUS
        )
        if (event.keyCode !in propias) return super.dispatchKeyEvent(event)
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount > 0) return true
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> siguienteCamara()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> camaraAnterior()
            else -> abrirAjustes()
        }
        return true
    }

    private fun dialogo() = AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    private fun abrirAjustes() {
        val nombreRadio = radios.firstOrNull { it.url == urlRadio }?.nombre ?: "Apagada"
        val opciones = arrayOf(
            "Cambiar de cámara cada: ${textoIntervalo(segundosRotacion)}",
            "Calidad del video: ${NOMBRES_CALIDAD[OPCIONES_CALIDAD.indexOf(calidad).coerceAtLeast(0)]}",
            "Música: $nombreRadio",
            "Actualizar lista de cámaras"
        )
        dialogo()
            .setTitle("Chile en Vivo")
            .setItems(opciones) { _, cual ->
                when (cual) {
                    0 -> elegirIntervalo()
                    1 -> elegirCalidad()
                    2 -> elegirRadio()
                    3 -> actualizarListaRemota(avisar = true)
                }
            }
            .setNegativeButton("Cerrar", null)
            .setOnDismissListener { pantallaCompleta() }
            .show()
    }

    private fun elegirIntervalo() {
        val etiquetas = OPCIONES_SEGUNDOS.map { "Cada " + textoIntervalo(it) }.toTypedArray()
        dialogo()
            .setTitle("Cambiar de cámara…")
            .setSingleChoiceItems(etiquetas, OPCIONES_SEGUNDOS.indexOf(segundosRotacion)) { d, cual ->
                segundosRotacion = OPCIONES_SEGUNDOS[cual]
                d.dismiss()
                programarRotacion()
                mostrarAviso(etiquetas[cual])
            }
            .setOnDismissListener { pantallaCompleta() }
            .show()
    }

    private fun elegirCalidad() {
        dialogo()
            .setTitle("Calidad del video")
            .setSingleChoiceItems(NOMBRES_CALIDAD, OPCIONES_CALIDAD.indexOf(calidad).coerceAtLeast(0)) { d, cual ->
                calidad = OPCIONES_CALIDAD[cual]
                d.dismiss()
                mostrarAviso("Calidad: " + NOMBRES_CALIDAD[cual])
                if (camaras.isNotEmpty()) cargarFuente() // recarga la cámara actual con la nueva calidad
            }
            .setOnDismissListener { pantallaCompleta() }
            .show()
    }

    private fun elegirRadio() {
        val nombres = (listOf("Apagada (sonido de las cámaras)") + radios.map { it.nombre }).toTypedArray()
        val actual = radios.indexOfFirst { it.url == urlRadio } + 1
        dialogo()
            .setTitle("Música")
            .setSingleChoiceItems(nombres, actual) { d, cual ->
                d.dismiss()
                if (cual == 0) {
                    urlRadio = ""
                    detenerRadio()
                    silenciarCamaras(false)
                    mostrarAviso("Música apagada")
                } else {
                    urlRadio = radios[cual - 1].url
                    iniciarRadio()
                    mostrarAviso("Música: " + radios[cual - 1].nombre)
                }
            }
            .setOnDismissListener { pantallaCompleta() }
            .show()
    }

    // ---------------------------------------------------------------- radio

    @OptIn(UnstableApi::class)
    private fun iniciarRadio() {
        detenerRadio()
        val url = urlRadio
        if (url.isEmpty()) return
        val nombre = radios.firstOrNull { it.url == url }?.nombre ?: "la radio"
        val datos = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setUserAgent("ChileEnVivo/1.0 (Android TV)")
            .setConnectTimeoutMs(10_000)
            .setReadTimeoutMs(15_000)
        val p = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(datos))
            .build()
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                mostrarAviso("No se pudo conectar con $nombre. Reintentando…")
                handler.postDelayed({
                    if (radio === p) { p.prepare(); p.play() }
                }, 15_000)
            }
        })
        p.setMediaItem(MediaItem.fromUri(url))
        p.volume = 0.8f
        p.prepare()
        p.play()
        radio = p
        silenciarCamaras(true)
    }

    private fun detenerRadio() {
        radio?.release()
        radio = null
    }

    private fun silenciarCamaras(silencio: Boolean) {
        web.evaluateJavascript("if (window.setMute) setMute($silencio);", null)
    }

    // ---------------------------------------------------------------- reproducción

    private fun siguienteCamara() {
        if (camaras.isEmpty()) return
        indiceCamara = (indiceCamara + 1) % camaras.size
        mostrarCamara()
    }

    private fun camaraAnterior() {
        if (camaras.isEmpty()) return
        indiceCamara = (indiceCamara - 1 + camaras.size) % camaras.size
        mostrarCamara()
    }

    private fun mostrarCamara() {
        indiceFuente = 0
        prefs.edit().putInt("ultima", indiceCamara).apply()
        val cam = camaras[indiceCamara]
        txtNombre.text = cam.nombre
        txtRegion.text = cam.region
        txtRegion.visibility = if (cam.region.isBlank()) View.GONE else View.VISIBLE
        cargarFuente()
        programarRotacion()
    }

    private fun programarRotacion() {
        handler.removeCallbacks(rotar)
        handler.postDelayed(rotar, segundosRotacion * 1000L)
    }

    private val rotar = Runnable { siguienteCamara() }

    private fun cargarFuente() {
        val cam = camaras[indiceCamara]
        val fuente = cam.fuentes[indiceFuente.coerceIn(0, cam.fuentes.size - 1)]
        reproduciendo = false
        val gen = ++generacion
        if (System.currentTimeMillis() > avisoHasta) mostrarEstado("Conectando…")

        when (fuente) {
            is Fuente.VideoYouTube -> cargarReproductor("playVideo('${fuente.id}')")
            is Fuente.CanalYouTube -> cargarReproductor("playChannel('${fuente.id}')")
            is Fuente.BusquedaCanal -> thread {
                val id = BuscadorEnVivo.buscar(fuente.canal, fuente.palabra)
                handler.post {
                    if (gen != generacion) return@post
                    if (id != null) cargarReproductor("playVideo('$id')")
                    else fuenteFallida("no está transmitiendo ahora")
                }
            }
        }

        // Si en un rato no empieza a reproducirse, probamos la siguiente fuente o cámara.
        handler.postDelayed({
            if (gen == generacion && !reproduciendo) fuenteFallida("no respondió a tiempo")
        }, ESPERA_ARRANQUE_MS)
    }

    private fun cargarReproductor(llamada: String) {
        val silencio = urlRadio.isNotEmpty()
        val config = "<script>window.CFG={mute:$silencio,calidad:'$calidad'};</script>"
        val html = plantillaReproductor
            .replace("<head>", "<head>$config")
            .replace("</body>", "<script>$llamada;</script></body>")
        web.loadDataWithBaseURL(ORIGEN, html, "text/html", "utf-8", null)
    }

    private fun fuenteFallida(motivo: String) {
        val cam = camaras.getOrNull(indiceCamara) ?: return
        generacion++ // invalida avisos pendientes de esta fuente
        (cam.fuentes.getOrNull(indiceFuente) as? Fuente.BusquedaCanal)?.let {
            BuscadorEnVivo.olvidar(it.canal, it.palabra)
        }
        if (indiceFuente + 1 < cam.fuentes.size) {
            indiceFuente++
            cargarFuente()
            return
        }
        mostrarAviso("Se saltó «${cam.nombre}»: $motivo")
        fallosSeguidos++
        if (fallosSeguidos >= camaras.size) {
            // Ninguna cámara responde: probablemente no hay internet. Esperamos y reintentamos.
            fallosSeguidos = 0
            handler.removeCallbacks(rotar)
            web.loadUrl("about:blank")
            avisoHasta = System.currentTimeMillis() + 60_000
            mostrarEstado("No se pudo conectar con ninguna cámara. Reintentando en 1 minuto…")
            handler.postDelayed({ siguienteCamara() }, 60_000L)
        } else {
            siguienteCamara()
        }
    }

    private inner class Puente {
        @JavascriptInterface
        fun onState(estado: String) {
            handler.post {
                when (estado) {
                    "1" -> { // reproduciendo
                        reproduciendo = true
                        fallosSeguidos = 0
                        if (System.currentTimeMillis() > avisoHasta) mostrarEstado(null)
                    }
                    "0" -> fuenteFallida("la transmisión terminó")
                }
            }
        }

        @JavascriptInterface
        fun onError(codigo: String) {
            val motivo = when (codigo) {
                "2" -> "dirección inválida"
                "5" -> "error del reproductor"
                "100" -> "el video ya no existe"
                "101", "150" -> "el dueño no permite verla fuera de YouTube"
                "152", "153" -> "YouTube bloqueó el reproductor"
                else -> "error $codigo de YouTube"
            }
            handler.post { if (!reproduciendo) fuenteFallida(motivo) }
        }
    }

    // ---------------------------------------------------------------- lista de cámaras

    private fun aplicarLista(lista: Lista) {
        camaras = lista.camaras
        radios = lista.radios.ifEmpty { RADIOS_POR_DEFECTO }
    }

    private fun cargarListaLocal(): Lista {
        prefs.getString("lista_remota", null)?.let { cache ->
            runCatching { ListaCamaras.parsear(cache) }.getOrNull()
                ?.takeIf { it.camaras.isNotEmpty() }?.let { return it }
        }
        return runCatching {
            ListaCamaras.parsear(assets.open("camaras.json").bufferedReader().use { it.readText() })
        }.getOrDefault(Lista(emptyList(), RADIOS_POR_DEFECTO))
    }

    /** Descarga la lista publicada en GitHub, para poder editarla sin reinstalar la app. */
    private fun actualizarListaRemota(avisar: Boolean = false) {
        val url = BuildConfig.URL_LISTA
        if (url.isBlank()) {
            if (avisar) mostrarAviso("Esta versión no tiene lista en línea")
            return
        }
        thread {
            val texto = runCatching {
                val con = URL("$url?t=${System.currentTimeMillis()}").openConnection() as HttpURLConnection
                con.connectTimeout = 8000
                con.readTimeout = 8000
                con.useCaches = false
                try { con.inputStream.bufferedReader().use { it.readText() } } finally { con.disconnect() }
            }.getOrNull()
            val nueva = texto?.let { runCatching { ListaCamaras.parsear(it) }.getOrNull() }
            handler.post {
                if (nueva == null || nueva.camaras.isEmpty()) {
                    if (avisar) mostrarAviso("No se pudo descargar la lista")
                } else {
                    prefs.edit().putString("lista_remota", texto).apply()
                    val estabaVacia = camaras.isEmpty()
                    val nombreActual = camaras.getOrNull(indiceCamara)?.nombre
                    aplicarLista(nueva)
                    indiceCamara = nueva.camaras.indexOfFirst { it.nombre == nombreActual }.takeIf { it >= 0 } ?: 0
                    indiceFuente = 0
                    if (avisar) mostrarAviso("Lista actualizada: ${nueva.camaras.size} cámaras")
                    if (estabaVacia) mostrarCamara()
                }
            }
        }
    }
}
