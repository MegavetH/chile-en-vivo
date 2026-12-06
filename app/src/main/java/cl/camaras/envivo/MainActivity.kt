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
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

class MainActivity : Activity() {

    companion object {
        /** YouTube exige un Referer que identifique a la app (si no, da error 152/153). */
        private const val REFERER = "https://cl.camaras.envivo/"
        private const val ESPERA_ARRANQUE_MS = 40_000L
        private val OPCIONES_MINUTOS = intArrayOf(1, 2, 3, 5, 10, 15, 30, 60)

        fun urlEmbed(idVideo: String?, canal: String? = null): String {
            val base = if (canal != null) "https://www.youtube.com/embed/live_stream?channel=" + canal + "&"
                       else "https://www.youtube.com/embed/" + idVideo + "?"
            return base + "autoplay=1&controls=0&rel=0&playsinline=1&iv_load_policy=3&modestbranding=1&fs=0"
        }

        /**
         * Se inyecta en cada página: deja solo el video más grande a pantalla completa, le da play,
         * avisa cuando realmente avanza, detecta errores de YouTube y, si la página tiene el video
         * dentro de un reproductor de YouTube incrustado, avisa a la app para abrirlo directo.
         */
        private const val JS_PANTALLA_COMPLETA = """
(function(){
  if (window.__cv) return; window.__cv = 1;
  var enYT = location.hostname.indexOf('youtube') >= 0;
  function avisar(fn, v) { try { Android[fn](String(v)); } catch(e) {} }
  var css = document.createElement('style');
  css.textContent = 'html,body{background:#000!important;overflow:hidden!important}' +
    'body *{visibility:hidden!important}' +
    'video.__cvsel{visibility:visible!important;position:fixed!important;top:0!important;left:0!important;' +
    'width:100vw!important;height:100vh!important;max-width:none!important;max-height:none!important;' +
    'z-index:2147483647!important;background:#000!important;object-fit:contain!important;transform:none!important}';
  (document.head || document.documentElement).appendChild(css);
  var ultimo = -1, avances = 0, avisado = false, ticks = 0, salto = false, errorAvisado = false;
  setInterval(function(){
    ticks++;
    if (enYT && !errorAvisado) {
      var err = document.querySelector('.ytp-error-content-wrap-reason, .ytp-error');
      var txt = err ? (err.textContent || '').trim() : '';
      if (txt) { errorAvisado = true; avisar('onError', txt.slice(0, 90)); return; }
    }
    if (!enYT && !salto) {
      var ifs = document.querySelectorAll('iframe');
      for (var k = 0; k < ifs.length; k++) {
        var src = ifs[k].src || ifs[k].getAttribute('data-src') || '';
        var m = src.match(/(?:youtube\.com|youtube-nocookie\.com)\/embed\/([A-Za-z0-9_-]{11})/);
        if (m) { salto = true; avisar('onYouTube', m[1]); return; }
      }
    }
    var vids = document.querySelectorAll('video'), mejor = null, area = 0;
    for (var i = 0; i < vids.length; i++) {
      var v = vids[i];
      var a = v.classList.contains('__cvsel') ? 1e12 : (v.videoWidth * v.videoHeight || v.clientWidth * v.clientHeight);
      if (a > area) { area = a; mejor = v; }
    }
    if (!mejor) {
      if (!enYT && !salto && ticks >= 5) {
        var grande = null, ga = 0, ifs2 = document.querySelectorAll('iframe');
        for (var q = 0; q < ifs2.length; q++) {
          var r = ifs2[q].getBoundingClientRect(), aa = r.width * r.height;
          if (aa > ga && (ifs2[q].src || '').indexOf('http') === 0) { ga = aa; grande = ifs2[q]; }
        }
        if (grande && ga > innerWidth * innerHeight * 0.15) { salto = true; location.href = grande.src; }
      }
      return;
    }
    if (!mejor.classList.contains('__cvsel')) {
      for (var j = 0; j < vids.length; j++) vids[j].classList.remove('__cvsel');
      mejor.classList.add('__cvsel');
      var p = mejor.parentElement;
      while (p && p !== document.body) { p.style.transform = 'none'; p.style.filter = 'none'; p = p.parentElement; }
    }
    if (mejor.paused) {
      if (ticks % 3 === 0) {
        var bs = document.querySelectorAll('.ytp-large-play-button, .vjs-big-play-button, .play-button, [aria-label*="Play"], [aria-label*="Reproducir"]');
        for (var b = 0; b < bs.length; b++) { try { bs[b].click(); } catch(e) {} }
      }
      mejor.muted = false;
      var pr = mejor.play();
      if (pr && pr.catch) pr.catch(function(){ mejor.muted = true; mejor.play().catch(function(){}); });
    }
    if (!mejor.paused && mejor.currentTime !== ultimo) { avances++; }
    ultimo = mejor.currentTime;
    if (avances >= 2 && !avisado) { avisado = true; avisar('onState', 1); }
    if (avisado && enYT && mejor.ended) { avisar('onState', 0); }
  }, 1500);
})();
"""
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var web: WebView
    private lateinit var txtNombre: TextView
    private lateinit var txtRegion: TextView
    private lateinit var txtEstado: TextView
    private val prefs by lazy { getSharedPreferences("ajustes", Context.MODE_PRIVATE) }

    private var camaras: List<Camara> = emptyList()
    private var indiceCamara = 0
    private var indiceFuente = 0
    private var generacion = 0
    private var reproduciendo = false
    private var fallosSeguidos = 0
    private var fuenteActual: Fuente? = null

    private var minutosRotacion: Int
        get() = prefs.getInt("minutos", 5)
        set(v) { prefs.edit().putInt("minutos", v).apply() }

    // ---------------------------------------------------------------- ciclo de vida

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        construirInterfaz()
        pantallaCompleta()

        camaras = cargarListaLocal()
        if (camaras.isEmpty()) {
            mostrarEstado("No hay cámaras en la lista")
        } else {
            indiceCamara = prefs.getInt("ultima", 0).coerceIn(0, camaras.size - 1)
            mostrarCamara()
        }
        actualizarListaRemota()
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
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            addJavascriptInterface(Puente(), "Android")
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            webChromeClient = WebChromeClient()
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    view.evaluateJavascript(JS_PANTALLA_COMPLETA, null)
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = false
            }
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

    /** Mensaje temporal en la parte superior (para saber por qué se saltó una cámara). */
    private var avisoHasta = 0L

    private fun mostrarAviso(texto: String) {
        avisoHasta = System.currentTimeMillis() + 8000
        mostrarEstado(texto)
        handler.removeCallbacks(limpiarAviso)
        handler.postDelayed(limpiarAviso, 8000)
    }

    private val limpiarAviso = Runnable { mostrarEstado(if (reproduciendo) null else "Conectando…") }

    // ---------------------------------------------------------------- control remoto

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) {
            return when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU,
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> true
                else -> super.dispatchKeyEvent(event)
            }
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_NUMPAD_ENTER -> { abrirAjustes(); return true }
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_NEXT -> { siguienteCamara(); return true }
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { camaraAnterior(); return true }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun abrirAjustes() {
        val etiquetas = OPCIONES_MINUTOS.map { if (it == 1) "Cada 1 minuto" else if (it == 60) "Cada 1 hora" else "Cada $it minutos" }
            .toTypedArray()
        val actual = OPCIONES_MINUTOS.indexOf(minutosRotacion).coerceAtLeast(0)
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Cambiar de cámara…")
            .setSingleChoiceItems(etiquetas, actual) { d, cual ->
                minutosRotacion = OPCIONES_MINUTOS[cual]
                d.dismiss()
                programarRotacion()
                mostrarEstado("Cambio de cámara: ${etiquetas[cual].lowercase()}")
                handler.postDelayed({ mostrarEstado(null) }, 4000)
            }
            .setNeutralButton("Actualizar lista") { _, _ -> actualizarListaRemota(avisar = true) }
            .setNegativeButton("Cerrar", null)
            .setOnDismissListener { pantallaCompleta() }
            .show()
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
        handler.postDelayed(rotar, minutosRotacion * 60_000L)
    }

    private val rotar = Runnable { siguienteCamara() }

    private fun cargarFuente() {
        val cam = camaras[indiceCamara]
        val fuente = cam.fuentes[indiceFuente]
        fuenteActual = fuente
        reproduciendo = false
        val gen = ++generacion
        if (System.currentTimeMillis() > avisoHasta) mostrarEstado("Conectando…")

        when (fuente) {
            is Fuente.VideoYouTube -> abrirYouTube(urlEmbed(fuente.id))
            is Fuente.CanalYouTube -> abrirYouTube(urlEmbed(null, fuente.id))
            is Fuente.Web -> web.loadUrl(fuente.url)
        }
        vigilar(gen)
    }

    /** Si en un rato no empieza a reproducirse, probamos la siguiente fuente o cámara. */
    private fun vigilar(gen: Int) {
        handler.postDelayed({
            if (gen == generacion && !reproduciendo) fuenteFallida("no respondió a tiempo")
        }, ESPERA_ARRANQUE_MS)
    }

    private fun abrirYouTube(url: String) {
        web.loadUrl(url, mapOf("Referer" to REFERER))
    }

    private fun fuenteFallida(motivo: String) {
        val cam = camaras.getOrNull(indiceCamara) ?: return
        generacion++ // invalida avisos pendientes de esta fuente
        mostrarAviso("Se saltó «" + cam.nombre + "»: " + motivo)
        if (indiceFuente + 1 < cam.fuentes.size) {
            indiceFuente++
            cargarFuente()
            return
        }
        fallosSeguidos++
        if (fallosSeguidos >= camaras.size) {
            // Ninguna cámara responde: probablemente no hay internet. Esperamos y reintentamos.
            fallosSeguidos = 0
            handler.removeCallbacks(rotar)
            generacion++
            web.loadUrl("about:blank")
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
            handler.post { if (!reproduciendo) fuenteFallida(codigo) }
        }

        @JavascriptInterface
        fun onYouTube(id: String) {
            handler.post { if (!reproduciendo && fuenteActual is Fuente.Web) abrirYouTube(urlEmbed(id)) }
        }

        @JavascriptInterface
        fun onApiReady(valor: String) { /* sin uso */ }
    }

    // ---------------------------------------------------------------- lista de cámaras

    private fun cargarListaLocal(): List<Camara> {
        prefs.getString("lista_remota", null)?.let { cache ->
            runCatching { ListaCamaras.parsear(cache) }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { return it }
        }
        return runCatching {
            ListaCamaras.parsear(assets.open("camaras.json").bufferedReader().use { it.readText() })
        }.getOrDefault(emptyList())
    }

    /** Descarga la lista publicada en GitHub, para poder editarla sin reinstalar la app. */
    private fun actualizarListaRemota(avisar: Boolean = false) {
        val url = BuildConfig.URL_LISTA
        if (url.isBlank()) {
            if (avisar) mostrarEstado("Esta versión no tiene lista en línea")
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
                if (nueva.isNullOrEmpty()) {
                    if (avisar) mostrarEstado("No se pudo descargar la lista")
                } else {
                    prefs.edit().putString("lista_remota", texto).apply()
                    val estabaVacia = camaras.isEmpty()
                    val nombreActual = camaras.getOrNull(indiceCamara)?.nombre
                    camaras = nueva
                    indiceCamara = nueva.indexOfFirst { it.nombre == nombreActual }.takeIf { it >= 0 } ?: 0
                    if (avisar) mostrarEstado("Lista actualizada: ${nueva.size} cámaras")
                    if (estabaVacia) mostrarCamara()
                }
                if (avisar) handler.postDelayed({ if (reproduciendo) mostrarEstado(null) }, 4000)
            }
        }
    }
}
