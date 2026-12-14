package es.boya.movil

import android.net.Uri

/** Lee el QR / código de vinculación de Boya: boya://link?v=1&h=ip1,ip2&p=47625&k=clave&n=PC */
object Pairing {
    class Data(val hosts: List<String>, val port: Int, val key: String, val name: String)

    private val IPV4 = Regex("^(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})\\.(\\d{1,3})$")

    /** Solo direcciones de red local: un QR malicioso no puede mandar tus avisos a internet. */
    fun privateIpv4(s: String): Boolean {
        val m = IPV4.matchEntire(s) ?: return false
        val o = m.groupValues.drop(1).map { it.toInt() }
        if (o.any { it > 255 }) return false
        return o[0] == 10 || (o[0] == 192 && o[1] == 168) || (o[0] == 172 && o[1] in 16..31)
    }

    fun parse(raw: String): Data? {
        val u = try { Uri.parse(raw.trim()) } catch (e: Exception) { return null }
        if (u.scheme != "boya" || u.host != "link") return null
        if (u.getQueryParameter("v") != "1") return null
        val hosts = (u.getQueryParameter("h") ?: "").split(",").map { it.trim() }.filter { privateIpv4(it) }.distinct().take(3)
        val port = u.getQueryParameter("p")?.toIntOrNull() ?: return null
        val key = u.getQueryParameter("k") ?: return null
        if (hosts.isEmpty() || port !in 1024..65535 || !Crypto.validKey(key)) return null
        val name = (u.getQueryParameter("n") ?: "").take(30)
        return Data(hosts, port, key, name)
    }
}
