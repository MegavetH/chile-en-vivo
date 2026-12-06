package cl.camaras.envivo

import org.json.JSONArray
import org.json.JSONObject

/** Una fuente concreta que se puede reproducir. */
sealed class Fuente {
    data class VideoYouTube(val id: String) : Fuente()
    data class CanalYouTube(val id: String) : Fuente()
    data class Web(val url: String) : Fuente()
}

data class Camara(val nombre: String, val region: String, val fuentes: List<Fuente>)

object ListaCamaras {

    private val idRegex = Regex("""(?:v=|youtu\.be/|/live/|/embed/|/shorts/)([A-Za-z0-9_-]{11})""")
    private val idSolo = Regex("""^[A-Za-z0-9_-]{11}$""")

    /** Acepta un ID de 11 caracteres o cualquier enlace de YouTube que lo contenga. */
    fun extraerIdYouTube(texto: String): String? {
        val t = texto.trim()
        if (idSolo.matches(t)) return t
        return idRegex.find(t)?.groupValues?.get(1)
    }

    fun parsear(json: String): List<Camara> {
        val raiz = JSONObject(json)
        val arr = raiz.optJSONArray("camaras") ?: JSONArray()
        val resultado = mutableListOf<Camara>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optBoolean("desactivada", false)) continue
            val fuentes = mutableListOf<Fuente>()

            when (val yt = o.opt("youtube")) {
                is JSONArray -> for (j in 0 until yt.length()) {
                    extraerIdYouTube(yt.optString(j))?.let { fuentes += Fuente.VideoYouTube(it) }
                }
                is String -> extraerIdYouTube(yt)?.let { fuentes += Fuente.VideoYouTube(it) }
            }
            o.optString("youtube_canal").takeIf { it.startsWith("UC") }?.let {
                fuentes += Fuente.CanalYouTube(it)
            }
            o.optString("web").takeIf { it.startsWith("http") }?.let { fuentes += Fuente.Web(it) }

            if (fuentes.isNotEmpty()) {
                resultado += Camara(
                    nombre = o.optString("nombre", "Cámara ${i + 1}"),
                    region = o.optString("region", ""),
                    fuentes = fuentes
                )
            }
        }
        return resultado
    }
}
