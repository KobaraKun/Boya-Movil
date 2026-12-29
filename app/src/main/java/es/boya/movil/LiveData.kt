package es.boya.movil

import org.json.JSONObject

/** Lo que enseña «Equipo en vivo», ya con sus textos. -1 = el PC no lo sabe (o aún no). */
class LiveData(
    val cpu: Int, val ghz: String, val ram: Int, val ramNote: String, val gpus: List<Gpu>,
    val temp: Int, val bat: Int, val batNote: String, val down: Rate?, val up: Rate?, val ping: Int
) {
    class Gpu(val label: String, val use: Int, val note: String)
    class Rate(val value: String, val unit: String)

    companion object {
        private fun n1(x: Double) = String.format("%.1f", x)
        private const val NB = "\u00A0"   // espacio que no se parte: «67 °C» siempre en la misma línea

        /** Por debajo de 1 Mb/s, en kb/s: un PC tranquilo no es un «0,0». */
        fun rate(bytes: Double): Rate {
            val k = bytes.coerceAtLeast(0.0) * 8 / 1000
            return if (k < 999.5) Rate(Math.round(k).toString(), "kb/s") else if (k < 99_950) Rate(n1(k / 1000), "Mb/s") else Rate(Math.round(k / 1000).toString(), "Mb/s")
        }

        fun shortName(n: String) = n.replace("(TM)", "").replace("(R)", "").replace(Regex("^NVIDIA "), "").replace(Regex(" Laptop GPU$"), " Laptop").trim()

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
                if (dn >= 0) rate(dn) else null, if (dn >= 0) rate(net?.optDouble("up", 0.0) ?: 0.0) else null, net?.optInt("ping", -1) ?: -1
            )
        }

        private fun gpus(sys: JSONObject): List<Gpu> {
            val a = sys.optJSONArray("gpus")
            val items = (0 until minOf(a?.length() ?: 0, 4)).mapNotNull { a?.optJSONObject(it) }.sortedBy { if (it.optString("k") == "d") 0 else 1 }   // la dedicada, primero
            if (items.isEmpty()) { val g = sys.optInt("gpu", -1); return if (g >= 0) listOf(Gpu("Gráfica", g, "")) else emptyList() }
            return items.map { g ->
                val notes = ArrayList<String>()
                notes.add(shortName(g.optString("n")))
                val mu = g.optInt("mu", -1)
                val mt = g.optInt("mt", -1)
                if (mt > 0 && mu >= 0) notes.add(n1(mu / 1024.0) + " de " + n1(mt / 1024.0) + NB + "GB")
                val t = g.optInt("t", -1)
                if (t > 0) notes.add("$t$NB°C")
                Gpu(if (items.size == 1) "Gráfica" else if (g.optString("k") == "d") "Gráfica dedicada" else "Gráfica integrada", g.optInt("u", -1), notes.filter { it.isNotBlank() }.joinToString(" · "))
            }
        }
    }
}
