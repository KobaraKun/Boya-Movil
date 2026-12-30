package es.boya.movil

import org.json.JSONObject

/** «Ampliar»: el móvil como segunda pantalla del PC. El monitor lo crea el PC (pant.js); aquí se decide cómo pedirlo y qué decir si no se puede. */
internal object Extend {
    /** Lo que dice el PC en scr-info: se puede, está apagado en Ajustes, falta instalarlo o la Boya del PC no lo conoce. */
    const val OK = "ok"
    const val OFF = "off"
    const val NONE = "none"
    const val OLD = "old"
    val sizes = listOf("small", "normal", "big")

    fun state(info: JSONObject): String = when (info.optString("ext", "")) { OK -> OK; OFF -> OFF; NONE -> NONE; else -> OLD }

    /** Lo que se manda al pedir la pantalla: la forma del móvil (largo entre corto), la letra y el lado. */
    fun request(w: Int, h: Int, size: String, left: Boolean): JSONObject {
        val a = maxOf(w, h)
        val b = minOf(w, h)
        val ratio = if (b > 0) Math.round(a * 1000.0 / b) / 1000.0 else 2.167
        return JSONObject().put("ratio", ratio).put("size", if (size in sizes) size else "normal").put("left", left)
    }

    /** Título y texto de lo que falta por hacer en el PC, o null si no falta nada. */
    fun missing(state: String): Pair<String, String>? = when (state) {
        NONE -> "Falta un paso en el PC" to "Instala la segunda pantalla una sola vez: Boya → Ajustes → Pantalla y control → Segunda pantalla."
        OFF -> "Está apagada en el PC" to "Enciéndela en Boya → Ajustes → Pantalla y control → Segunda pantalla."
        OLD -> "Actualiza Boya en el PC" to "La segunda pantalla necesita Boya 0.46 o superior en el PC."
        else -> null
    }

    val guide = listOf(
        "Si la acabas de instalar, espera 40 segundos: se quita sola.",
        "En el PC, pulsa Windows + P, luego la flecha hacia abajo e Intro. Repítelo hasta que vuelva la imagen.",
        "Si no vuelve, apaga el PC manteniendo el botón 10 segundos y enciéndelo.",
        "Si sigue en negro, entra en modo seguro: apágalo así tres veces mientras arranca. En la pantalla azul, Solucionar problemas → Opciones avanzadas → Configuración de inicio → Reiniciar, y pulsa 4. Puede pedirte la clave de BitLocker, que está en tu cuenta de Microsoft.",
        "En el Administrador de dispositivos → Adaptadores de pantalla, clic derecho en Virtual Display Driver → Desinstalar, y reinicia."
    )
}
