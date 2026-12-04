package store.lbp2pchollosfer.player

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

data class Channel(
    val id: String,
    val name: String,
    val group: String,
    val url: String,
    val logo: String,
    val nowTitle: String?,
    val nowStartMs: Long,
    val nowEndMs: Long,
    val nextTitle: String?,
    val direct: String = "",
    val alts: List<String> = emptyList(),
)

data class CatItem(
    val title: String,
    val group: String?,
    val count: Int,
    val header: Boolean,
)

object Api {
    /** Entradas a la app, de la preferida a la de reserva. Las dos primeras van por IP directa (sin Cloudflare). */
    private val HOSTS_POR_DEFECTO = listOf("app.purovicio.store", "app.katara89.online", "app.follaresvivir.online", "app.mazcotulamasviral.health")

    /** Entradas a la app. Se actualizan solas desde GitHub (entradas.json), sin publicar una APK nueva. */
    @Volatile
    var HOSTS: List<String> = HOSTS_POR_DEFECTO

    private const val LISTA_URL = "https://raw.githubusercontent.com/fermin90088-prog/p2ptv-android/main/entradas.json"
    private val HOST_RE = Regex("^[a-z0-9]([a-z0-9.-]{0,60}[a-z0-9])?\\.[a-z]{2,}$")

    /** Ajustes que se cambian desde entradas.json, sin APK nueva: "ajustes": {"maxAltura":1080,"reintentosTrozos":5,"reintentosCanal":5,"bufferMinMs":15000,"bufferMaxMs":40000,"modelos":{"AFTSS":{"maxAltura":720}}} */
    @Volatile
    var AJUSTES: JSONObject = JSONObject()

    private fun parseAjustes(txt: String?) {
        try {
            AJUSTES = JSONObject(txt ?: "").optJSONObject("ajustes") ?: JSONObject()
        } catch (e: Exception) {
        }
    }

    /** Valor de un ajuste: primero el del modelo del aparato (por prefijo), luego el general, y si no hay, el de por defecto */
    fun ajusteInt(nombre: String, defecto: Int): Int {
        try {
            val modelos = AJUSTES.optJSONObject("modelos")
            if (modelos != null) {
                val ks = modelos.keys()
                while (ks.hasNext()) {
                    val k = ks.next()
                    if (android.os.Build.MODEL.startsWith(k, ignoreCase = true)) {
                        val o = modelos.optJSONObject(k)
                        if (o != null && o.has(nombre)) return o.optInt(nombre, defecto)
                    }
                }
            }
            return AJUSTES.optInt(nombre, defecto)
        } catch (e: Exception) {
            return defecto
        }
    }

    private fun parseHosts(txt: String?): List<String>? {
        if (txt.isNullOrBlank()) return null
        return try {
            val arr = JSONObject(txt).optJSONArray("hosts") ?: return null
            val list = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val h = arr.optString(i, "").trim().lowercase()
                if (HOST_RE.matches(h) && h !in list) list.add(h)
            }
            if (list.isEmpty()) null else list.distinct().take(10)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Pone la lista de entradas: la última guardada en el aparato primero y, si GitHub contesta, la nueva.
     * Devuelve el texto nuevo para guardarlo, o null si no hay cambios. Llamar fuera del hilo principal.
     */
    fun refreshHosts(savedJson: String?): String? {
        parseHosts(savedJson)?.let { HOSTS = it }
        parseAjustes(savedJson)
        try {
            val c = URL(LISTA_URL + "?t=" + System.currentTimeMillis()).openConnection() as HttpURLConnection
            c.connectTimeout = 3000
            c.readTimeout = 3000
            c.setRequestProperty("User-Agent", "P2PTV-Android")
            val txt = try {
                if (c.responseCode in 200..299) c.inputStream.bufferedReader().use { it.readText() } else null
            } finally {
                c.disconnect()
            }
            val nueva = parseHosts(txt)
            if (nueva != null) {
                parseAjustes(txt)
                HOSTS = nueva
                return txt
            }
        } catch (e: Exception) {
        }
        return null
    }

    @Volatile
    var BASE: String = "https://app.purovicio.store"

    /**
     * Prueba cada entrada (la última que funcionó, primero) y se queda con la primera que contesta.
     * Llamar siempre fuera del hilo principal.
     */
    fun pickBase(saved: String?): String {
        val order = (listOfNotNull(saved?.takeIf { it in HOSTS }) + HOSTS).distinct()
        for (h in order) {
            try {
                val c = URL("https://" + h + "/").openConnection() as HttpURLConnection
                c.connectTimeout = 4000
                c.readTimeout = 4000
                c.setRequestProperty("User-Agent", "P2PTV-Android")
                val ok = try { c.responseCode in 200..399 } finally { c.disconnect() }
                if (ok) {
                    BASE = "https://" + h
                    return BASE
                }
            } catch (e: Exception) {
            }
        }
        return BASE
    }
    const val PAGE_SIZE = 60

    /** Sesión del cliente (se guarda en el aparato tras entrar con el PIN) */
    @Volatile
    var token: String? = null

    class Unauthorized : RuntimeException("login")

    /** Devuelve (sesión, "") si el PIN vale, o (null, mensaje de error) */
    fun login(pin: String): Pair<String?, String> {
        val conn = URL(BASE + "/app-api/auth/pin-login").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.connectTimeout = 10000
        conn.readTimeout = 15000
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("User-Agent", "P2PTV-Android")
        try {
            conn.outputStream.use { it.write(("{\"pin\":\"" + pin + "\"}").toByteArray()) }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            val o = JSONObject(text)
            return if (o.optBoolean("ok")) Pair(o.optString("token"), "")
            else Pair(null, o.optString("error", "No se pudo entrar"))
        } finally {
            conn.disconnect()
        }
    }

    private fun get(path: String): String {
        val conn = URL(BASE + path).openConnection() as HttpURLConnection
        conn.connectTimeout = 10000
        conn.readTimeout = 25000
        conn.setRequestProperty("User-Agent", "P2PTV-Android")
        token?.let { conn.setRequestProperty("Authorization", "Bearer " + it) }
        try {
            if (conn.responseCode == 401) throw Unauthorized()
            if (conn.responseCode !in 200..299) throw RuntimeException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun cleanTitle(raw: String): String =
        raw.replace(Regex("^(ES|ESP|EU)\\s*[|:\\-]+\\s*"), "").trim().ifEmpty { raw }

    private fun str(o: JSONObject, key: String): String? =
        if (o.isNull(key)) null else o.optString(key, "").ifEmpty { null }

    private fun ms(s: String?): Long {
        if (s == null || s.length < 19) return 0L
        return try {
            val f = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US)
            f.timeZone = TimeZone.getTimeZone("UTC")
            f.parse(s.replace(' ', 'T').substring(0, 19))?.time ?: 0L
        } catch (e: Exception) {
            0L
        }
    }

    fun categories(): List<CatItem> {
        val arr = JSONArray(get("/app-api/m3u/groups"))
        val out = ArrayList<CatItem>()
        for (i in 0 until arr.length()) {
            val country = arr.getJSONObject(i)
            val flag = country.optString("flag", "")
            val name = country.optString("name", "")
            out.add(CatItem("$flag $name".trim(), null, 0, true))
            val groups = country.optJSONArray("groups") ?: continue
            for (j in 0 until groups.length()) {
                val g = groups.getJSONObject(j)
                val title = g.optString("group_title", "")
                out.add(CatItem(cleanTitle(title), title, g.optInt("count", 0), false))
            }
        }
        return out
    }

    fun channels(group: String?, search: String?, page: Int): List<Channel> {
        val qs = StringBuilder("?relay=1&page=$page")
        if (!search.isNullOrEmpty()) {
            qs.append("&search=").append(URLEncoder.encode(search, "UTF-8"))
        } else if (!group.isNullOrEmpty()) {
            qs.append("&group=").append(URLEncoder.encode(group, "UTF-8"))
        }
        val arr = JSONArray(get("/app-api/m3u/channels$qs"))
        val out = ArrayList<Channel>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val url = o.optString("stream_url", "")
            if (url.isEmpty()) continue
            var logo = str(o, "logo") ?: ""
            if (logo.startsWith("/")) logo = BASE + logo
            out.add(
                Channel(
                    id = o.optString("id", ""),
                    name = o.optString("name", "Canal"),
                    group = cleanTitle(o.optString("group_title", "")),
                    url = url,
                    logo = logo,
                    nowTitle = str(o, "now_title"),
                    nowStartMs = ms(str(o, "now_start")),
                    nowEndMs = ms(str(o, "now_end")),
                    nextTitle = str(o, "next_title"),
                    direct = str(o, "direct_url") ?: "",
                )
            )
        }
        return out
    }

    private fun postJson(path: String, body: JSONObject): Int {
        return try {
            val conn = URL(BASE + path).openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 8000
            conn.readTimeout = 10000
            conn.setRequestProperty("Content-Type", "application/json")
            conn.setRequestProperty("User-Agent", "P2PTV-Android")
            token?.let { conn.setRequestProperty("Authorization", "Bearer " + it) }
            conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            conn.disconnect()
            code
        } catch (e: Exception) {
            -1
        }
    }

    /** Avisa al panel de que este aparato está viendo un canal (cada 30 s) */
    fun watchPing(device: String, room: String, name: String) =
        postJson("/app-api/watch/ping", JSONObject().put("device", device).put("room", room).put("name", name))

    fun watchStop(device: String) = postJson("/app-api/watch/stop", JSONObject().put("device", device))

    /** ¿Está encendido el P2P para este usuario? (cualquier fallo = apagado) */
    fun p2pEnabled(): Boolean = try {
        JSONObject(get("/app-api/p2p/config")).optBoolean("enabled", false)
    } catch (e: Exception) {
        false
    }

    /** Lista de canales de unas categorías (id y dirección) para que el administrador los pruebe */
    fun probeList(groups: String): List<Pair<String, String>> {
        return try {
            val conn = URL(BASE + "/app-api/health/list?groups=" + URLEncoder.encode(groups, "UTF-8")).openConnection() as HttpURLConnection
            conn.connectTimeout = 10000
            conn.readTimeout = 30000
            token?.let { conn.setRequestProperty("Authorization", "Bearer " + it) }
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()
            val arr = JSONArray(text)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Pair(o.getString("id"), o.getString("url"))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Envía al panel qué canales han reproducido (solo lo acepta el administrador) */
    fun reportHealth(batch: List<Triple<String, Boolean, Int>>): Boolean {
        return try {
            val conn = URL(BASE + "/app-api/health/report").openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.doOutput = true
            conn.connectTimeout = 10000
            conn.readTimeout = 15000
            conn.setRequestProperty("Content-Type", "application/json")
            token?.let { conn.setRequestProperty("Authorization", "Bearer " + it) }
            val arr = org.json.JSONArray()
            for (t in batch) {
                arr.put(org.json.JSONObject().put("id", t.first).put("ok", t.second).put("ms", t.third))
            }
            val body = org.json.JSONObject().put("results", arr).toString()
            conn.outputStream.use { it.write(body.toByteArray()) }
            val code = conn.responseCode
            conn.disconnect()
            code in 200..299
        } catch (e: Exception) {
            false
        }
    }
}
