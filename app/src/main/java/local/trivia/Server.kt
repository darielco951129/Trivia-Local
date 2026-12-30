package local.trivia
import android.content.Context
import org.json.*
import java.io.*
import java.net.*
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.concurrent.thread

class Player(val id: String, val profile: String, val name: String, val avatar: String, val host: Boolean) {
    var score = 0; var correct = 0; var wrong = 0; var connected = true; var seen = now()
}
class Game(val pool: List<JSONObject>, val seconds: Int, val target: Int) {
    val id = UUID.randomUUID().toString(); val token = UUID.randomUUID().toString(); val code = id.take(5).uppercase()
    val players = LinkedHashMap<String, Player>(); val answers = HashSet<String>(); val used = HashSet<JSONObject>()
    var hostId = ""; var status = "lobby"; var q: JSONObject? = null; var asked = 0
    var deadline = 0L; var revealUntil = 0L; var paused = 0L; var winner = ""
}
fun now() = System.currentTimeMillis()
class Fail(val code: Int, msg: String) : Exception(msg)
val LEVELS = listOf("facil", "medio", "dificil")

fun parseQuestions(text: String): List<JSONObject> {
    val a = JSONArray(text.removePrefix("\uFEFF"))
    require(a.length() > 0) { "El archivo está vacío" }
    return (0 until a.length()).map { i ->
        val q = a.getJSONObject(i)
        require(q.optString("pregunta").isNotBlank() && q.optString("categoria").isNotBlank() &&
            q.optJSONArray("opciones")?.length() == 4 && q.opt("respuesta_correcta") is Int &&
            q.getInt("respuesta_correcta") in 0..3 && q.optString("dificultad") in LEVELS) { "Pregunta ${i + 1} no válida" }
        q
    }
}

class Server(private val ctx: Context, port: Int = 5000, private val forward: ((ByteArray) -> ByteArray)? = null) {
    private val rooms = LinkedHashMap<String, Game>()
    private val prefs = ctx.getSharedPreferences("profiles", 0)
    private val socket = if (forward == null) ServerSocket(port) else ServerSocket(port, 50, InetAddress.getByName("127.0.0.1"))
    private val workers = Executors.newFixedThreadPool(24)
    private val bundled by lazy { ctx.assets.list("preguntas")!!.flatMap { parseQuestions(asset("preguntas/$it").decodeToString()) } }
    private fun questions() = bundled + (File(ctx.filesDir, "preguntas").listFiles()?.flatMap { parseQuestions(it.readText()) } ?: emptyList())
    private fun asset(p: String) = ctx.assets.open(p).use { it.readBytes() }

    init {
        thread { while (true) { val c = socket.accept(); workers.execute { runCatching { serve(c) }; runCatching { c.close() } } } }
        thread { while (true) { Thread.sleep(500); synchronized(rooms) { rooms.values.forEach(::sync) } } }
    }

    private fun serve(c: Socket) {
        c.soTimeout = 5000
        c.getOutputStream().apply { write(respond(BufferedInputStream(c.getInputStream()))); flush() }
    }

    fun respond(input: InputStream, remote: Boolean = false): ByteArray {
        fun line(): String { val b = StringBuilder(); while (true) { val x = input.read(); if (x < 0 || x == 10) break; if (x != 13) b.append(x.toChar()); require(b.length < 8000) }; return b.toString() }
        val (method, url) = line().split(" ")
        val headers = HashMap<String, String>()
        while (true) { val l = line(); if (l.isEmpty()) break; headers[l.substringBefore(':').lowercase()] = l.substringAfter(':').trim(); require(headers.size < 60) }
        val n = headers["content-length"]?.toInt() ?: 0
        require(n in 0..100000)
        val body = ByteArray(n).also { DataInputStream(input).readFully(it) }.decodeToString()
        if (forward != null && url.startsWith("/api/")) try {
            val bytes = body.toByteArray()
            return forward.invoke("$method $url HTTP/1.1\r\nX-Host-Token: ${headers["x-host-token"] ?: ""}\r\nContent-Length: ${bytes.size}\r\n\r\n".toByteArray() + bytes)
        } catch (e: Exception) {
            return "HTTP/1.1 503 Sin Bluetooth\r\nContent-Type: application/json\r\nConnection: close\r\n\r\n{\"error\":\"Sin conexión Bluetooth\"}".toByteArray()
        }
        val path = url.substringBefore('?')
        val query = url.substringAfter('?', "").split('&').associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8") }
        var status = 200; var type = "application/json"
        val out: ByteArray = try {
            if (remote && !path.startsWith("/api/")) throw Fail(404, "No encontrado")
            if (path.startsWith("/api/")) {
                val data = if (method == "POST") JSONObject(body.ifBlank { "{}" }) else JSONObject()
                synchronized(rooms) { api(path, query, data, headers["x-host-token"] ?: "") }.toString().toByteArray()
            } else {
                val p = URLDecoder.decode(path, "UTF-8"); if (".." in p) throw Fail(404, "No encontrado")
                type = when (p.substringAfterLast('.')) { "js" -> "application/javascript"; "css" -> "text/css"; "svg" -> "image/svg+xml"; "png" -> "image/png"; "jpg" -> "image/jpeg"; else -> "text/html" }
                asset(if (p.startsWith("/img/")) p.drop(1) else "web" + if (p == "/") "/index.html" else p)
            }
        } catch (e: Exception) {
            status = if (e is Fail) e.code else if (e is IOException) 404 else 400
            type = "application/json"; JSONObject().put("error", e.message).toString().toByteArray()
        }
        return "HTTP/1.1 $status OK\r\nContent-Type: $type; charset=utf-8\r\nContent-Length: ${out.size}\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n".toByteArray() + out
    }

    private fun sync(g: Game) {
        val t = now()
        g.players.values.forEach { if (!it.host && t - it.seen > 35000) it.connected = false }
        if (g.status == "lobby") g.players.values.removeAll { !it.host && t - it.seen > 70000 }
        if (g.status == "question" && (t >= g.deadline || g.players.values.filter { it.connected }.all { it.id in g.answers })) reveal(g)
        if (g.status == "reveal" && t >= g.revealUntil) advance(g)
    }
    private fun reveal(g: Game) { g.status = "reveal"; g.revealUntil = now() + 4000 }
    private fun finish(g: Game) {
        g.status = "finished"
        val best = g.players.values.maxOfOrNull { it.score }
        g.winner = g.players.values.filter { it.score == best }.joinToString(", ") { it.name }
    }
    private fun advance(g: Game) {
        val top = g.players.values.maxOfOrNull { it.score } ?: 0
        if (g.asked > 0 && top >= g.target) return finish(g)
        if (g.used.size == g.pool.size) g.used.clear()
        val level = maxOf(top * 3 / g.target, g.asked / 5).coerceAtMost(2)
        g.q = g.pool.filter { it !in g.used }.shuffled().minByOrNull { Math.abs(LEVELS.indexOf(it.getString("dificultad")) - level) }
        g.used.add(g.q!!); g.asked++; g.answers.clear(); g.status = "question"; g.deadline = now() + g.seconds * 1000
    }

    private fun state(g: Game): JSONObject {
        sync(g)
        val q = g.q?.takeIf { g.status == "question" || g.status == "reveal" }?.let { JSONObject(it.toString()) }
        if (g.status == "question") listOf("respuesta_correcta", "explicacion", "fuente").forEach { q?.remove(it) }
        val list = g.players.values.sortedWith(compareBy({ -it.score }, { it.name.lowercase() })).mapIndexed { i, p ->
            JSONObject().put("id", p.id).put("name", p.name).put("avatar", p.avatar).put("score", p.score).put("correct", p.correct)
                .put("wrong", p.wrong).put("connected", p.connected).put("is_host", p.host).put("rank", i + 1)
        }
        return JSONObject().put("active", g.status != "cancelled").put("room_id", g.id).put("code", g.code).put("status", g.status)
            .put("question_number", g.asked).put("total", g.pool.size).put("question", q ?: JSONObject.NULL)
            .put("remaining", if (g.status == "question") maxOf(0L, g.deadline - now()) / 1000.0 else 0)
            .put("players", JSONArray(list)).put("winner", g.winner)
    }
    private fun profile(id: String) = prefs.getString(id, null)?.let { JSONObject(it) }
    private fun ok() = JSONObject().put("ok", true)

    private fun api(path: String, query: Map<String, String>, d: JSONObject, token: String): JSONObject {
        val rid = d.optString("room_id"); val pid = d.optString("player_id")
        fun room() = rooms[rid] ?: throw Fail(404, "La sala ya no existe")
        when (path) {
            "/api/profile" -> return JSONObject().put("profile", profile(query["id"] ?: "") ?: JSONObject.NULL)
            "/api/profile/save" -> {
                val id = d.optString("id"); UUID.fromString(id)
                val name = d.optString("name").trim().replace(Regex("\\s+"), " ").take(20)
                if (name.isEmpty()) throw Fail(400, "Nombre inválido")
                val p = JSONObject().put("id", id).put("name", name).put("avatar", d.optString("avatar", "⭐").take(8))
                prefs.edit().putString(id, p.toString()).apply(); return JSONObject().put("profile", p)
            }
            "/api/questions/summary" -> return questions().let { q -> JSONObject().put("count", q.size).put("categories", JSONArray(q.map { it.getString("categoria") }.distinct().sorted())) }
            "/api/rooms" -> return JSONObject().put("rooms", JSONArray(rooms.values.filter { it.status == "lobby" && it.players.size < 8 }.map {
                val h = it.players[it.hostId]!!
                JSONObject().put("id", it.id).put("host", h.name).put("avatar", h.avatar).put("players", it.players.size).put("capacity", 8).put("status", "Esperando jugadores")
            }))
            "/api/state" -> return rooms[query["room"]]?.let { state(it) } ?: JSONObject().put("active", false)
            "/api/rooms/create", "/api/rooms/join" -> {
                val p = profile(d.optString("profile_id")) ?: throw Fail(400, "Registra tu perfil primero")
                val create = path.endsWith("create")
                val g = if (create) {
                    val cats = d.optJSONArray("categories")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
                    val diff = d.optString("difficulty", "todas")
                    val pool = questions().filter { (cats.isEmpty() || it.getString("categoria") in cats) && (diff == "todas" || it.getString("dificultad") == diff) }
                    if (pool.isEmpty()) throw Fail(400, "No hay preguntas con esos filtros")
                    rooms.clear()
                    Game(pool, d.optInt("seconds", 30).coerceIn(5, 60), d.optInt("target", 1000).coerceAtLeast(100))
                } else room()
                val player = g.players.values.find { it.profile == p.getString("id") } ?: run {
                    if (g.status != "lobby") throw Fail(409, "La partida ya comenzó")
                    if (g.players.size >= 8) throw Fail(409, "La sala está llena")
                    Player(UUID.randomUUID().toString(), p.getString("id"), p.getString("name"), p.getString("avatar"), create).also { g.players[it.id] = it }
                }
                player.connected = true; player.seen = now()
                if (create) { g.hostId = player.id; rooms[g.id] = g }
                return ok().put("room_id", g.id).put("player_id", player.id).put("host_token", if (create) g.token else "").put("code", g.code)
            }
            "/api/heartbeat" -> { val p = room().players[pid] ?: throw Fail(404, "Sesión inexistente"); p.connected = true; p.seen = now(); return ok() }
            "/api/leave" -> { rooms[rid]?.let { if (pid != it.hostId) it.players.remove(pid) }; return ok() }
            "/api/answer" -> {
                val g = room(); val p = g.players[pid] ?: throw Fail(403, "Jugador no reconocido")
                if (g.status != "question" || now() > g.deadline) throw Fail(409, "La pregunta está cerrada")
                val a = d.opt("answer"); if (a !is Int || a !in 0..3) throw Fail(400, "Respuesta inválida")
                if (!g.answers.add(pid)) throw Fail(409, "Ya respondiste")
                val right = a == g.q!!.getInt("respuesta_correcta")
                if (right) { p.correct++; p.score += 100 * (LEVELS.indexOf(g.q!!.getString("dificultad")) + 1) } else p.wrong++
                sync(g); return ok()
            }
        }
        if (!path.startsWith("/api/admin/")) throw Fail(404, "No encontrado")
        val g = room(); if (token != g.token) throw Fail(403, "No autorizado")
        when (path.substringAfterLast('/')) {
            "start" -> if (g.status == "lobby") advance(g) else throw Fail(409, "Ya iniciada")
            "next" -> if (g.status == "question" || g.status == "reveal") advance(g)
            "reveal" -> if (g.status == "question") reveal(g)
            "pause" -> if (g.status == "question") { g.paused = g.deadline - now(); g.status = "paused" }
            "resume" -> if (g.status == "paused") { g.deadline = now() + g.paused; g.status = "question" }
            "finish" -> finish(g)
            "kick" -> if (pid != g.hostId) g.players.remove(pid)
            "cancel" -> g.status = "cancelled"
            else -> throw Fail(404, "Acción desconocida")
        }
        return ok().put("state", state(g))
    }
}
