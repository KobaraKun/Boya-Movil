package es.boya.movil

/** La forma de un widget según el sitio que ocupa, en dp. 0 = el lanzador no lo dice: la mediana, que es la de siempre. */
enum class WidgetSize {
    ROW, SMALL, MID, BIG;

    companion object {
        fun of(w: Int, h: Int): WidgetSize = when {
            h in 1 until 130 -> ROW
            w in 1 until 280 -> SMALL
            h >= 290 -> BIG
            else -> MID
        }
    }
}
