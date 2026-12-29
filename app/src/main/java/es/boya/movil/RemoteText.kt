package es.boya.movil

/** Resumen de cada grupo de ajustes del PC, para saber cómo está sin abrirlo. Si el PC manda un grupo o una opción que esta versión no conoce, se deja sin resumen. */
object RemoteText {
    private fun low(t: String) = t.replaceFirstChar { it.lowercase() }

    fun of(g: RGroup, v: Map<String, Any>): String {
        fun item(k: String) = g.items.firstOrNull { it.key == k }
        fun opt(k: String): String { val i = item(k) ?: return ""; val cur = v[k] ?: return ""; return i.options.firstOrNull { it.second == cur }?.first ?: "" }
        fun list(k: String): List<*> = v[k] as? List<*> ?: emptyList<Any>()
        fun join(vararg t: String): String = t.filter { it.isNotEmpty() }.mapIndexed { i, s -> if (i == 0) s else low(s) }.joinToString(", ")
        return when (g.id) {
            "look" -> join(opt("theme"), opt("accent"), opt("bgStyle").let { if (it == "Normal") "" else it })
            "pos" -> join(opt("pos"), opt("display").let { if (it == "Principal") "Pantalla principal" else it })
            "behav" -> opt("expandOn").let { if (it.isEmpty()) "" else "Se abre " + low(it) }
            "tabs" -> { val i = item("hiddenTabs") ?: return ""; if ("hiddenTabs" !in v) return ""; val hid = list("hiddenTabs"); val n = i.options.size; "${i.options.count { it.second.toString() !in hid }} de $n" }
            "compact" -> join(opt("compactInfo"), opt("compactWidth"))
            "alerts" -> opt("toastMs").let { if (it == "Hasta clic") "Hasta que hagas clic" else if (it.endsWith(" s")) it.dropLast(1) + "segundos" else it }
            "dock" -> opt("dock")
            "apps" -> when (v["appsOnlyActive"]) { true -> "Solo las que suenan"; false -> "Todas"; else -> "" }
            "pcalerts" -> { val n = g.items.count { v[it.key] == true }; if (g.items.none { it.key in v }) "" else if (n == 0) "Ninguno" else "$n de ${g.items.size}" }
            "clip" -> when (v["clipSync"]) { true -> "Compartido"; false -> "Apagado"; else -> "" }
            "phone" -> { val n = list("phoneBlockWords").size; if (n == 0) "Sin palabras bloqueadas" else if (n == 1) "1 palabra bloqueada" else "$n palabras bloqueadas" }
            "sys" -> opt("lang")
            else -> ""
        }
    }

    /** Pocas opciones y cortas: caben en una barra. Si no, van en etiquetas sueltas. */
    fun fitsBar(o: List<Pair<String, Any>>) = o.size in 2..3 && o.all { it.first.length <= 12 }
}
