package es.boya.movil

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Una petición cifrada a Boya (protocolo v1). Prueba primero la última dirección que funcionó. */
object Net {
    /** code: 200, 400, 401, 429 (respuesta del PC) o -1 (no hubo respuesta). json: respuesta descifrada si fue 200. */
    class Result(val code: Int, val host: String, val json: JSONObject?)

    fun post(key: ByteArray, hosts: List<String>, port: Int, lastHost: String, json: JSONObject, readTimeoutMs: Int): Result {
        val ordered = if (lastHost in hosts) listOf(lastHost) + hosts.filter { it != lastHost } else hosts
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
}
