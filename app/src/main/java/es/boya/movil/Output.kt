package es.boya.movil

/** Cómo se enseña una salida de sonido del PC. Windows las llama «Altavoces (Realtek(R) Audio)» o «Auriculares (JBL Bar)»: se deja delante la parte que la distingue. */
class Output(val id: String, val title: String, val sub: String, val kind: Int) {
    companion object {
        const val SPEAKER = 0
        const val HEADPHONES = 1
        const val SCREEN = 2

        // entre paréntesis suele ir la marca del aparato; con estas palabras es solo la tarjeta de sonido y no dice nada
        private val CARD = Regex("realtek|high definition|nvidia|\\bamd\\b|intel|usb audio|usb pnp|conexant|smart sound|audio device|dispositivo de", RegexOption.IGNORE_CASE)
        private val HEAD = Regex("auricular|headphone|headset|casco|earbud|\\bbuds|airpods", RegexOption.IGNORE_CASE)
        private val WIRE = Regex("hdmi|displayport|nvidia high|amd high", RegexOption.IGNORE_CASE)

        fun of(id: String, name: String): Output {
            val n = name.replace("(R)", "").replace("(TM)", "").replace(Regex("\\s+"), " ").trim()
            val i = n.indexOf(" (")
            if (i <= 0 || !n.endsWith(")")) return Output(id, n.ifEmpty { "Salida" }, "", if (HEAD.containsMatchIn(n)) HEADPHONES else if (WIRE.containsMatchIn(n)) SCREEN else SPEAKER)
            val out = n.substring(0, i)
            val inn = n.substring(i + 2, n.length - 1).replace(Regex("^\\d+- ?"), "").trim()
            if (inn.isEmpty() || CARD.containsMatchIn(inn)) return Output(id, out, inn, if (WIRE.containsMatchIn(n)) SCREEN else if (HEAD.containsMatchIn(out)) HEADPHONES else SPEAKER)
            // a muchos altavoces Bluetooth Windows los llama «Auriculares»: aquí solo cuenta el nombre del aparato
            return Output(id, inn, out, if (HEAD.containsMatchIn(inn)) HEADPHONES else SPEAKER)
        }
    }
}
