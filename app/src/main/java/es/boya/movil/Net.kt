package es.boya.movil

import org.json.JSONObject
import java.net.Inet4Address
import java.net.HttpURLConnection
import java.net.NetworkInterface
import java.net.URL
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorCompletionService
import java.util.concurrent.Executors

/** Una petición cifrada a Boya (protocolo v1). Prueba primero la última dirección que funcionó. */
object Net {
    /** code: 200, 400, 401, 429 (respuesta del PC) o -1 (no hubo respuesta). json: respuesta descifrada si fue 200. */
    class Result(val code: Int, val host: String, val json: JSONObject?)

    fun post(key: ByteArray, hosts: List<String>, port: Int, lastHost: String, json: JSONObject, readTimeoutMs: Int, big: Boolean = false): Result {
        val ordered = (listOf(lastHost).filter { it.isNotEmpty() } + hosts).distinct()
        val r = tryHosts(key, ordered, port, json, readTimeoutMs, big)
        if (r.code != -1) return r
        // Ninguna dirección conocida responde: el PC puede haber cambiado de red (otro Wi-Fi o la zona Wi-Fi de este móvil).
        // Se busca en las redes en las que está el móvil; solo vale quien sepa descifrar con la clave de enlace.
        val found = discover(key, port) ?: return r
        return tryHosts(key, listOf(found), port, json, readTimeoutMs, big)
    }

    private fun tryHosts(key: ByteArray, ordered: List<String>, port: Int, json: JSONObject, readTimeoutMs: Int, big: Boolean = false): Result {
        for (h in ordered) {
            var c: HttpURLConnection? = null
            try {
                json.put("v", 1).put("t", System.currentTimeMillis())
                val body = Crypto.seal(key, json.toString(), Crypto.AAD_REQ).toByteArray(Charsets.US_ASCII)
                c = URL("http://$h:$port/boya/v1").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.doOutput = true
                c.connectTimeout = 2500
                c.readTimeout = readTimeoutMs
                c.setRequestProperty("Content-Type", "text/plain")
                if (big) c.setRequestProperty("X-Boya-Big", "1")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { it.write(body) }
                val code = c.responseCode
                if (code == 200) {
                    val resp = c.inputStream.bufferedReader().use { it.readText() }
                    val j = try { JSONObject(Crypto.open(key, resp, Crypto.AAD_RES)) } catch (e: Exception) { null }
                    return Result(200, h, j)
                }
                if (code == 400 || code == 401 || code == 429) return Result(code, h, null)
            } catch (e: Exception) {
                // siguiente dirección
            } finally {
                c?.disconnect()
            }
        }
        return Result(-1, "", null)
    }

    // ---------- búsqueda del PC en las redes locales ----------
    private val scanLock = Any()
    private var lastScan = 0L
    private var scanFails = 0

    /** Como mucho una búsqueda por minuto (cada 5 min si falló varias veces seguidas), para no molestar a la red. */
    private fun discover(key: ByteArray, port: Int): String? {
        synchronized(scanLock) {
            val now = System.currentTimeMillis()
            val wait = if (scanFails >= 3) 300_000L else 60_000L
            if (now - lastScan < wait) return null
            lastScan = now
            val found = try { scan(key, port) } catch (e: Exception) { null }
            scanFails = if (found != null) 0 else scanFails + 1
            return found
        }
    }

    /** Direcciones del mismo /24 de cada red privada en la que está el móvil (Wi-Fi, zona Wi-Fi, USB…), sin la propia. */
    private fun candidates(): List<String> {
        val out = LinkedHashSet<String>()
        val nets = NetworkInterface.getNetworkInterfaces() ?: return emptyList()
        var subnets = 0
        for (ni in nets) {
            if (!ni.isUp || ni.isLoopback) continue
            for (ia in ni.interfaceAddresses) {
                val a = ia.address
                if (a !is Inet4Address || !a.isSiteLocalAddress) continue
                if (subnets >= 3) break
                val b = a.address.map { it.toInt() and 0xff }
                val own = b[3]
                for (i in 1..254) if (i != own) out.add("${b[0]}.${b[1]}.${b[2]}.$i")
                subnets++
            }
        }
        return out.toList()
    }

    private fun scan(key: ByteArray, port: Int): String? {
        val list = candidates()
        if (list.isEmpty()) return null
        val pool = Executors.newFixedThreadPool(48)
        try {
            val done = ExecutorCompletionService<String?>(pool)
            for (h in list) done.submit(Callable<String?> { if (ping(key, h, port)) h else null })
            for (i in list.indices) {
                val r = try { done.take().get() } catch (e: Exception) { null }
                if (r != null) return r
            }
            return null
        } finally {
            pool.shutdownNow()
        }
    }

    /** true solo si responde un Boya que descifra con nuestra clave (la respuesta va cifrada y autenticada). */
    private fun ping(key: ByteArray, host: String, port: Int): Boolean {
        var c: HttpURLConnection? = null
        try {
            val j = JSONObject().put("type", "ping").put("v", 1).put("t", System.currentTimeMillis()).put("id", java.util.UUID.randomUUID().toString())
            val body = Crypto.seal(key, j.toString(), Crypto.AAD_REQ).toByteArray(Charsets.US_ASCII)
            c = URL("http://$host:$port/boya/v1").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.connectTimeout = 700
            c.readTimeout = 1500
            c.setRequestProperty("Content-Type", "text/plain")
            c.setFixedLengthStreamingMode(body.size)
            c.outputStream.use { it.write(body) }
            if (c.responseCode != 200) return false
            val resp = c.inputStream.bufferedReader().use { it.readText() }
            Crypto.open(key, resp, Crypto.AAD_RES)
            return true
        } catch (e: Exception) {
            return false
        } finally {
            c?.disconnect()
        }
    }
}
