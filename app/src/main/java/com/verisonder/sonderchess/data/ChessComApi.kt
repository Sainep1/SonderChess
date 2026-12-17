package com.verisonder.sonderchess.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Публичный профиль игрока и его рейтинги. */
data class Profile(
    val username: String,
    val avatar: String?,
    val name: String? = null,
    val location: String? = null,
    /** Двухбуквенный код страны, например "MA". */
    val country: String? = null,
    /** Миллисекунды. */
    val joined: Long? = null,
    val followers: Int? = null,
    /** Все завершённые партии, сумма по рейтинговым записям. */
    val totalGames: Int? = null,
    /** По каждому контролю времени ("rapid", "blitz", "bullet", "daily"): победы, поражения, ничьи и лучший рейтинг. */
    val records: Map<String, Record> = emptyMap(),
    val rapid: Int?,
    val blitz: Int?,
    val bullet: Int?,
    val daily: Int?,
    val puzzles: Int?,
    /** Когда достигнут лучший рейтинг в задачах, самый низкий рейтинг и лучший результат Puzzle Rush. */
    val puzzlesBestAt: Long? = null,
    val puzzlesLowest: Int? = null,
    val puzzleRush: Int? = null,
)

data class Record(
    val win: Int,
    val loss: Int,
    val draw: Int,
    val best: Int?,
)

/** Задача Chess.com: начальная позиция и PGN её решения. */
data class Puzzle(
    val title: String,
    val fen: String,
    val pgn: String,
    val url: String,
)

/** Одна партия из вашего публичного архива (быстрые партии и по переписке; партий с ботами в нём нет). */
data class ArchiveGame(
    val id: String,
    val url: String,
    val pgn: String,
    val timeClass: String,
    val endTime: Long,
    val white: String,
    val black: String,
    val whiteRating: Int?,
    val blackRating: Int?,
    val whiteResult: String,
    val blackResult: String,
    /** Точность по разбору на Chess.com, если он был. */
    val whiteAccuracy: Double? = null,
    val blackAccuracy: Double? = null,
)

/**
 * Официальный публичный API Chess.com (https://api.chess.com/pub). Аккаунт и ключ не нужны;
 * он отдаёт профиль, рейтинги и завершённые партии любого игрока.
 */
object ChessComApi {
    private const val BASE = "https://api.chess.com/pub/player/"
    private val avatars = ConcurrentHashMap<String, String>()
    private val noAvatar = ConcurrentHashMap.newKeySet<String>()

    /** Где хранятся ответы, чтобы профиль и партии были видны офлайн. Задаётся при запуске. */
    @Volatile
    var cacheDir: File? = null

    /** true, если последний ответ взят из сохранённой копии, потому что Chess.com недоступен. */
    @Volatile
    var offline = false
        private set

    private fun cacheFile(url: String): File? =
        cacheDir?.let { dir ->
            val name =
                java.security.MessageDigest
                    .getInstance("SHA-1")
                    .digest(url.toByteArray())
                    .joinToString("") { "%02x".format(it) }
            File(dir, name)
        }

    /** Забывает все сохранённые ответы (при смене выбранного аккаунта). */
    fun clearSaved() {
        cacheDir?.listFiles()?.forEach { it.delete() }
        months.clear()
    }

    /** Архив месяца, предшествующего текущему: партии в нём не меняются после окончания месяца. */
    private fun finishedMonth(url: String): Boolean {
        val m = Regex("""/games/(\d{4})/(\d{2})$""").find(url) ?: return false
        val now = java.util.Calendar.getInstance()
        val y = m.groupValues[1].toInt()
        val mo = m.groupValues[2].toInt()
        return y * 12 + mo < now.get(java.util.Calendar.YEAR) * 12 + now.get(java.util.Calendar.MONTH) + 1
    }

    /**
     * Читает [url] и сохраняет ответ; офлайн берёт последний сохранённый ответ. С [savedOnly]
     * читает только сохранённый ответ (null, если его нет) и никогда не выходит в сеть.
     */
    private fun get(
        url: String,
        savedOnly: Boolean = false,
    ): String? {
        val file = cacheFile(url)
        if (savedOnly) return file?.takeIf { it.exists() }?.readText()
        if (file != null && file.exists() && finishedMonth(url)) return file.readText()
        return try {
            fetch(url)?.also { body ->
                offline = false
                file?.let { f ->
                    runCatching {
                        val tmp = File(f.path + ".tmp")
                        tmp.writeText(body)
                        tmp.renameTo(f)
                    }
                }
            }
        } catch (e: IOException) {
            if (file != null && file.exists()) {
                offline = true
                file.readText()
            } else {
                throw e
            }
        }
    }

    private fun fetch(url: String): String? {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000
        conn.readTimeout = 20000
        conn.setRequestProperty("Accept", "application/json")
        conn.setRequestProperty("User-Agent", "SonderChess (Android; https://github.com/Verisonder/SonderChess)")
        return try {
            when (conn.responseCode) {
                in 200..299 -> conn.inputStream.bufferedReader().use { it.readText() }
                404 -> null
                else -> throw IllegalStateException("Chess.com ответил ошибкой ${conn.responseCode}.")
            }
        } finally {
            conn.disconnect()
        }
    }

    private fun user(u: String) = URLEncoder.encode(u.trim().lowercase(), "UTF-8")

    /** Профиль и рейтинги или null, если такого игрока нет. */
    suspend fun profile(
        username: String,
        savedOnly: Boolean = false,
    ): Profile? =
        withContext(Dispatchers.IO) {
            val p = get(BASE + user(username), savedOnly)?.let { JSONObject(it) } ?: return@withContext null
            val s = runCatching { get(BASE + user(username) + "/stats", savedOnly)?.let { JSONObject(it) } }.getOrNull()

            fun rating(key: String) =
                s
                    ?.optJSONObject(key)
                    ?.optJSONObject("last")
                    ?.optInt("rating")
                    ?.takeIf { it > 0 }
            val avatar = p.optString("avatar").takeIf { it.startsWith("https://") }
            avatar?.let { avatars[p.optString("username").lowercase()] = it }
            Profile(
                // "username" приходит в нижнем регистре; ссылка на профиль хранит настоящее написание.
                username =
                    p.optString("url").substringAfterLast('/', "").takeIf { it.equals(p.optString("username"), true) }
                        ?: p.optString("username").ifBlank { username },
                avatar = avatar,
                rapid = rating("chess_rapid"),
                blitz = rating("chess_blitz"),
                bullet = rating("chess_bullet"),
                daily = rating("chess_daily"),
                puzzles =
                    s
                        ?.optJSONObject("tactics")
                        ?.optJSONObject("highest")
                        ?.optInt("rating")
                        ?.takeIf { it > 0 },
                puzzlesBestAt =
                    s
                        ?.optJSONObject("tactics")
                        ?.optJSONObject("highest")
                        ?.optLong("date")
                        ?.takeIf { it > 0 }
                        ?.times(1000L),
                puzzlesLowest =
                    s
                        ?.optJSONObject("tactics")
                        ?.optJSONObject("lowest")
                        ?.optInt("rating")
                        ?.takeIf { it > 0 },
                puzzleRush =
                    s
                        ?.optJSONObject("puzzle_rush")
                        ?.optJSONObject("best")
                        ?.optInt("score")
                        ?.takeIf { it > 0 },
                name = p.optString("name").takeIf { it.isNotBlank() },
                location = p.optString("location").trim().takeIf { it.isNotBlank() && it.any(Char::isLetterOrDigit) },
                country = p.optString("country").substringAfterLast('/', "").takeIf { it.length == 2 },
                joined = p.optLong("joined").takeIf { it > 0 }?.times(1000L),
                followers = if (p.has("followers")) p.optInt("followers") else null,
                records =
                    listOf("rapid", "blitz", "bullet", "daily")
                        .mapNotNull { k ->
                            val o = s?.optJSONObject("chess_$k") ?: return@mapNotNull null
                            val r = o.optJSONObject("record") ?: return@mapNotNull null
                            k to
                                Record(
                                    r.optInt("win"),
                                    r.optInt("loss"),
                                    r.optInt("draw"),
                                    o.optJSONObject("best")?.optInt("rating")?.takeIf {
                                        it >
                                            0
                                    },
                                )
                        }.toMap(),
                totalGames =
                    listOf("chess_daily", "chess_rapid", "chess_blitz", "chess_bullet")
                        .sumOf { k ->
                            s?.optJSONObject(k)?.optJSONObject("record")?.let { r -> r.optInt("win") + r.optInt("loss") + r.optInt("draw") }
                                ?: 0
                        }.takeIf { it > 0 },
            )
        }

    /** Уже прочитанные архивы месяцев по URL (текущий месяц всегда читается заново). */
    private val months = ConcurrentHashMap<String, List<ArchiveGame>>()

    private fun parseMonth(body: String): List<ArchiveGame> {
        val games = JSONObject(body).optJSONArray("games") ?: return emptyList()
        return (0 until games.length()).mapNotNull { i ->
            val g = games.getJSONObject(i)
            if (g.optString("rules") != "chess") return@mapNotNull null
            val pgn = g.optString("pgn").ifBlank { return@mapNotNull null }
            val url = g.optString("url")
            val w = g.getJSONObject("white")
            val b = g.getJSONObject("black")
            val kind = if (url.contains("/daily/")) "daily" else "live"
            ArchiveGame(
                id = "$kind-" + url.substringAfterLast('/'),
                url = url,
                pgn = pgn,
                timeClass = g.optString("time_class"),
                endTime = g.optLong("end_time") * 1000L,
                white = w.optString("username"),
                black = b.optString("username"),
                whiteRating = w.optInt("rating").takeIf { it > 0 },
                blackRating = b.optInt("rating").takeIf { it > 0 },
                whiteResult = w.optString("result"),
                blackResult = b.optString("result"),
                whiteAccuracy = g.optJSONObject("accuracies")?.optDouble("white")?.takeIf { !it.isNaN() },
                blackAccuracy = g.optJSONObject("accuracies")?.optDouble("black")?.takeIf { !it.isNaN() },
            )
        }
    }

    private suspend fun monthsOf(
        username: String,
        count: Int,
        savedOnly: Boolean = false,
    ): List<ArchiveGame> =
        withContext(Dispatchers.IO) {
            val list = get(BASE + user(username) + "/games/archives", savedOnly)?.let { JSONObject(it) } ?: return@withContext emptyList()
            val arr = list.optJSONArray("archives") ?: return@withContext emptyList()
            val urls = (maxOf(0, arr.length() - count) until arr.length()).map { arr.getString(it) }
            val newest = urls.lastOrNull()
            coroutineScope {
                urls
                    .map { u ->
                        async {
                            months[u]?.takeIf { u != newest }
                                ?: runCatching { get(u, savedOnly)?.let { parseMonth(it) } }.getOrNull()?.also { months[u] = it }
                                ?: emptyList()
                        }
                    }.awaitAll()
            }.flatten().sortedByDescending { it.endTime }
        }

    /** Ваши последние партии в стандартные шахматы, сначала новые, из последних [months] месячных архивов. */
    suspend fun recentGames(
        username: String,
        months: Int = 2,
        savedOnly: Boolean = false,
    ): List<ArchiveGame> = monthsOf(username, months, savedOnly)

    /** Все партии начиная с [sinceMillis] (0 = все), сначала новые. */
    suspend fun gamesSince(
        username: String,
        sinceMillis: Long,
    ): List<ArchiveGame> {
        val count =
            if (sinceMillis <= 0L) {
                1000
            } else {
                val days = (System.currentTimeMillis() - sinceMillis) / 86_400_000L
                (days / 28 + 2).toInt()
            }
        return monthsOf(username, count).filter { it.endTime >= sinceMillis }
    }

    /** Задача дня Chess.com или случайная; сохраняется, чтобы последняя открывалась офлайн. */
    suspend fun puzzle(random: Boolean): Puzzle? =
        withContext(Dispatchers.IO) {
            val body = get("https://api.chess.com/pub/puzzle" + if (random) "/random" else "") ?: return@withContext null
            val o = JSONObject(body)
            Puzzle(
                title = o.optString("title"),
                fen = o.optString("fen"),
                pgn = o.optString("pgn").replace("\r", ""),
                url = o.optString("url"),
            ).takeIf { it.fen.isNotBlank() && it.pgn.isNotBlank() }
        }

    /** Ссылка на аватар игрока (кешируется) или null, если его нет. */
    suspend fun avatar(username: String): String? {
        val key = username.lowercase()
        avatars[key]?.let { return it }
        if (key in noAvatar) return null
        return withContext(Dispatchers.IO) {
            val a =
                runCatching {
                    get(BASE + user(username))?.let { JSONObject(it).optString("avatar") }?.takeIf { it.startsWith("https://") }
                }.getOrNull()
            if (a != null) avatars[key] = a else noAvatar.add(key)
            a
        }
    }

    /** Ссылка на профиль Chess.com (chess.com/member/ИМЯ) в присланном тексте, если есть. */
    fun findMember(text: String): String? =
        Regex("""chess\.com/(?:[a-z]{2}/)?member/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
}
