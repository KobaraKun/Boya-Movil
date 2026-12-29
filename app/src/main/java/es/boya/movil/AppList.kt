package es.boya.movil

/** Reparto de la lista. `placed` son las bloqueadas al ordenar: al tocar un interruptor la fila no salta de sitio bajo el dedo. */
object AppList {
    class App(val pkg: String, val label: String)

    /** (se envían, bloqueadas). `mode`: 0 todas, 1 las que se envían, 2 las bloqueadas. */
    fun split(apps: List<App>, placed: Set<String>, query: String, mode: Int): Pair<List<App>, List<App>> {
        val q = query.trim()
        val (off, on) = apps.filter { q.isEmpty() || it.label.contains(q, ignoreCase = true) }.partition { it.pkg in placed }
        return Pair(if (mode == 2) emptyList() else on, if (mode == 1) emptyList() else off)
    }
}
