package es.boya.movil

import org.json.JSONObject

/** Lo que enseña «Equipo en vivo», ya con sus textos. -1 = el PC no lo sabe (o aún no). */
class LiveData(
    val cpu: Int, val ghz: String, val ram: Int, val ramNote: String, val gpus: List<Gpu>,
    val temp: Int, val bat: Int, val batNote: String, val down: String, val up: String, val ping: Int
) {
    class Gpu(val label: String, val use: Int, val note: String)

    companion object {
        private fun n1(x: Double) = String.format("%.1f", x)
        private fun mbps(b: Double): String { val m = b * 8 / 1e6; return if (m >= 100) String.format("%.0f", m) else n1(m) }

        fun of(st: JSONObject): LiveData {
            val sys = st.optJSONObject("sys") ?: JSONObject()
            val used = sys.optDouble("ramUsed", -1.0)
            val total = sys.optDouble("ramTotal", -1.0)
            val mhz = sys.optInt("mhz", -1)
            val net = sys.optJSONObject("net")
            val dn = net?.optDouble("dn", -1.0) ?: -1.0
            val bat = st.optInt("bat", -1)
            return LiveData(
                sys.optInt("cpu", -1), if (mhz > 0) n1(mhz / 1000.0) + " GHz" else "",
                sys.optInt("ram", -1), if (total > 0 && used >= 0) n1(used) + " de " + n1(total) + " GB" else "",
                gpus(sys), sys.optInt("temp", -1).coerceAtMost(150), bat.coerceAtMost(100), if (st.optBoolean("chg", false)) "Cargando" else "En batería",
                if (dn >= 0) mbps(dn) else "", mbps((net?.optDouble("up", 0.0) ?: 0.0).coerceAtLeast(0.0)), net?.optInt("ping", -1) ?: -1
            )
        }

        private fun gpus(sys: JSONObject): List<Gpu> {
            val a = sys.optJSONArray("gpus")
            val items = (0 until minOf(a?.length() ?: 0, 4)).mapNotNull { a?.optJSONObject(it) }.sortedBy { if (it.optString("k") == "d") 0 else 1 }   // la dedicada, primero
            if (items.isEmpty()) { val g = sys.optInt("gpu", -1); return if (g >= 0) listOf(Gpu("Gráfica", g, "")) else emptyList() }
            return items.map { g ->
                val notes = ArrayList<String>()
                notes.add(g.optString("n"))
                val mu = g.optInt("mu", -1)
                val mt = g.optInt("mt", -1)
                if (mt > 0 && mu >= 0) notes.add(n1(mu / 1024.0) + " de " + n1(mt / 1024.0) + " GB")
                val t = g.optInt("t", -1)
                if (t > 0) notes.add("$t °C")
                Gpu(if (items.size == 1) "Gráfica" else if (g.optString("k") == "d") "Gráfica dedicada" else "Gráfica integrada", g.optInt("u", -1), notes.filter { it.isNotBlank() }.joinToString(" · "))
            }
        }
    }
}
