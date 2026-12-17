package com.verisonder.sonderchess.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.verisonder.sonderchess.core.Classifier
import com.verisonder.sonderchess.core.Game
import com.verisonder.sonderchess.core.OpeningBook
import com.verisonder.sonderchess.core.Pgn
import com.verisonder.sonderchess.core.PositionEval
import com.verisonder.sonderchess.core.Review
import com.verisonder.sonderchess.data.ArchiveGame
import com.verisonder.sonderchess.data.ChessCom
import com.verisonder.sonderchess.data.ChessComApi
import com.verisonder.sonderchess.data.FetchedGame
import com.verisonder.sonderchess.data.Player
import com.verisonder.sonderchess.data.Profile
import com.verisonder.sonderchess.data.SavedGame
import com.verisonder.sonderchess.data.Store
import com.verisonder.sonderchess.engine.Stockfish
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface Screen {
    data object Home : Screen

    data object AllGames : Screen

    data object Puzzles : Screen

    /** Вкладка «Игра»: боты, Stockfish и произвольная доска. */
    data object PlayTab : Screen

    data object More : Screen

    /** Вкладка «Разбор»: вставьте ссылку на партию, ссылку на профиль или PGN. */
    data object Paste : Screen

    /** Свободная доска анализа: играйте за обе стороны, расставляйте позиции, спрашивайте Stockfish. */
    data object Play : Screen

    /** Партия против Stockfish выбранной вами силы. */
    data object Bot : Screen

    data object Theme : Screen

    /** Статистика; [open] (контроль времени, например "rapid") — уже развёрнутый раздел. */
    data class Stats(
        val open: String? = null,
    ) : Screen

    data class Game(
        val id: String,
    ) : Screen

    data class Loading(
        val message: String,
    ) : Screen

    data class Analysing(
        val white: String,
        val black: String,
        val done: Int,
        val total: Int,
        val fen: String = com.verisonder.sonderchess.core.Position.START_FEN,
    ) : Screen

    data class PickSide(
        val fetched: FetchedGame,
    ) : Screen

    /** После первой присланной партии: выбрать аккаунт игрока, которым вы, судя по всему, являетесь, или отказаться. */
    data class ConfirmMe(
        val fetched: FetchedGame,
        val white: Boolean,
    ) : Screen

    data class Summary(
        val id: String,
    ) : Screen

    data class Board(
        val id: String,
        val ply: Int,
    ) : Screen

    data class Failed(
        val message: String,
    ) : Screen
}

/** Открытый разбор: сохранённая партия и оценки ходов, построенные по ней. */
data class Opened(
    val saved: SavedGame,
    val review: Review,
)

/**
 * Состояние всего приложения. Живёт, пока жив процесс, поэтому анализ продолжается
 * при повороте экрана и когда приложение в фоне.
 */
object AppModel {
    var screen by mutableStateOf<Screen>(Screen.Home)
    var opened by mutableStateOf<Opened?>(null)
        private set
    var history by mutableStateOf<List<SavedGame>>(emptyList())
        private set

    /** Ваш профиль Chess.com и последние партии, если известно имя пользователя. */
    var profile by mutableStateOf<Profile?>(null)
        private set
    var archive by mutableStateOf<List<ArchiveGame>>(emptyList())
        private set
    var accountBusy by mutableStateOf(false)
        private set

    /** Был ли включён Stockfish при прошлом открытии доски анализа. */
    var playEngine = false

    /** Соперник, выбранный в прошлый раз на вкладке «Игра», и выбор цвета (0 белые, 1 случайно, 2 чёрные). */
    var botLevel = 2
    var botColour = 0

    /** Скрыта ли на главной карточка «Выберите игрока Chess.com» (кнопка «Не сейчас»). */
    var connectHidden by mutableStateOf(false)
        private set

    fun hideConnect(hidden: Boolean) {
        connectHidden = hidden
        store.connectHidden = hidden
    }

    /** Рейтинг, заданный для произвольного бота. */
    var dialElo = 1500

    /** Играете ли вы белыми в текущей партии с ботом. */
    var botWhite = true

    /** Задачи, встроенные в приложение (Lichess, CC0); читаются один раз. */
    private var puzzleBook: com.verisonder.sonderchess.core.PuzzleBook? = null
    private var puzzlesSeen: MutableSet<String>? = null

    var puzzleRating by mutableIntStateOf(1200)
        private set
    var puzzleStreak by mutableIntStateOf(0)
        private set

    /** Какая вкладка задач открыта (0 — офлайн-задачи, 1 — задача дня); сохраняется при переключении вкладок. */
    var puzzleTab by mutableIntStateOf(0)

    /** Офлайн-задача на доске. Остаётся, пока вы не нажмёте «Далее», даже если уйти с экрана. */
    var currentPuzzle by mutableStateOf<com.verisonder.sonderchess.core.OfflinePuzzle?>(null)
        private set

    private suspend fun puzzlePack(): com.verisonder.sonderchess.core.PuzzleBook =
        puzzleBook ?: withContext(Dispatchers.IO) {
            // puzzles.dat — сжатый gzip список; обычное имя не даёт инструментам сборки его трогать.
            com.verisonder.sonderchess.core.PuzzleBook.parse(
                java.util.zip
                    .GZIPInputStream(app.assets.open("puzzles.dat"))
                    .bufferedReader()
                    .use { it.readText() },
            )
        }.also { puzzleBook = it }

    /** Задача, на которой вы остановились (в том числе после перезапуска приложения), либо новая. */
    suspend fun puzzleNow(): com.verisonder.sonderchess.core.OfflinePuzzle? {
        currentPuzzle?.let { return it }
        val saved =
            runCatching {
                val id = store.currentPuzzle
                puzzlePack().puzzles.firstOrNull { it.id == id }
            }.getOrNull()
        return saved?.also { currentPuzzle = it } ?: nextPuzzle()
    }

    /** Новая задача, близкая к вашему рейтингу, которую вы ещё не видели. */
    suspend fun nextPuzzle(): com.verisonder.sonderchess.core.OfflinePuzzle? =
        withContext(Dispatchers.IO) {
            runCatching {
                val seen = puzzlesSeen ?: store.puzzlesSeen().toMutableSet().also { puzzlesSeen = it }
                puzzlePack().pick(puzzleRating, seen)?.also { p ->
                    seen.add(p.id)
                    store.markPuzzleSeen(p.id)
                    store.currentPuzzle = p.id
                    store.currentPuzzleScored = false
                }
            }.getOrNull()
        }.also { currentPuzzle = it }

    /** Засчитывает задачу один раз: [clean] — решена без неверных ходов, подсказок и показа решения. */
    fun recordPuzzle(
        p: com.verisonder.sonderchess.core.OfflinePuzzle,
        clean: Boolean,
    ): Int? {
        // Каждая задача засчитывается один раз, сколько бы вы к ней ни возвращались.
        if (store.currentPuzzle == p.id && store.currentPuzzleScored) return null
        store.currentPuzzleScored = true
        val before = puzzleRating
        puzzleRating =
            com.verisonder.sonderchess.core.PuzzleBook
                .newRating(before, p.rating, clean, store.puzzlesPlayed)
        puzzleStreak = if (clean) puzzleStreak + 1 else 0
        store.puzzleRating = puzzleRating
        store.puzzleStreak = puzzleStreak
        store.puzzlesPlayed = store.puzzlesPlayed + 1
        return puzzleRating - before
    }

    var accountError by mutableStateOf<String?>(null)
        private set
    var username by mutableStateOf<String?>(null)
        private set

    /** Используемые цвета доски и набор фигур. */
    var board by mutableStateOf(Themes.boards[0])
        private set
    var pieces by mutableStateOf(Themes.pieces[0])
        private set

    fun useBoard(t: BoardTheme) {
        board = t
        store.boardTheme = t.id
    }

    fun usePieces(p: PieceSet) {
        pieces = p
        store.pieceSet = p.id
    }

    /** Параметры оформления (страница «Тема»). */
    var soundSet by mutableStateOf("default")
        private set
    var background by mutableStateOf("default")
        private set
    var coordinates by mutableStateOf(true)
        private set
    var highlightLast by mutableStateOf(true)
        private set
    var showArrows by mutableStateOf(true)
        private set
    var animation by mutableStateOf(2)
        private set

    /** Увеличивается при сохранении нового своего фона, чтобы он перезагрузился. */
    var backgroundVersion by mutableStateOf(0)
        private set

    fun useSoundSet(id: String) {
        soundSet = id
        store.soundSet = id
    }

    fun useBackground(id: String) {
        background = id
        store.background = id
        if (id == "custom") backgroundVersion++
    }

    fun useCoordinates(v: Boolean) {
        coordinates = v
        store.coordinates = v
    }

    fun useHighlightLast(v: Boolean) {
        highlightLast = v
        store.highlightLast = v
    }

    fun useShowArrows(v: Boolean) {
        showArrows = v
        store.showArrows = v
    }

    fun useAnimation(v: Int) {
        animation = v
        store.animation = v
    }

    /** Партия, открытая на странице партии. */
    var viewing by mutableStateOf<GameView?>(null)
        private set

    /** Открывает партию (из архива и/или ваших разборов) на странице партии. */
    fun openGame(
        saved: SavedGame?,
        archived: ArchiveGame?,
    ) {
        val v =
            runCatching {
                if (archived != null) {
                    val game = Pgn.parse(archived.pgn)
                    val meWhite = !archived.black.equals(username, true)
                    val mine = if (meWhite) archived.whiteResult else archived.blackResult
                    val myRating = if (meWhite) archived.whiteRating else archived.blackRating
                    val before =
                        archive
                            .filter { it.timeClass == archived.timeClass && it.endTime < archived.endTime }
                            .maxByOrNull { it.endTime }
                            ?.let { if (it.black.equals(username, true)) it.blackRating else it.whiteRating }
                    GameView(
                        id = archived.id,
                        game = game,
                        white = saved?.white ?: Player(archived.white, archived.whiteRating, false, null),
                        black = saved?.black ?: Player(archived.black, archived.blackRating, false, null),
                        meWhite = meWhite,
                        clocks = Pgn.clocks(archived.pgn),
                        ending = Pgn.endingOf(game.headers["Termination"]),
                        result =
                            when {
                                mine == "win" -> 1
                                mine in setOf("agreed", "repetition", "stalemate", "insufficient", "50move", "timevsinsufficient") -> 0
                                else -> -1
                            },
                        myRating = myRating,
                        ratingChange = if (myRating != null && before != null) myRating - before else null,
                        timeClass = archived.timeClass,
                        archived = archived,
                        saved = saved,
                    )
                } else {
                    val sv = saved ?: return
                    val r = sv.game.result
                    GameView(
                        id = sv.id,
                        game = sv.game,
                        white = sv.white,
                        black = sv.black,
                        meWhite = sv.meWhite,
                        clocks = emptyList(),
                        ending = Pgn.endingOf(sv.game.headers["Termination"]),
                        result =
                            when (r) {
                                "1/2-1/2" -> 0
                                "1-0" -> if (sv.meWhite) 1 else -1
                                "0-1" -> if (sv.meWhite) -1 else 1
                                else -> null
                            },
                        myRating = if (sv.meWhite) sv.white.rating else sv.black.rating,
                        ratingChange = null,
                        timeClass = sv.id.substringBefore('-'),
                        archived = null,
                        saved = sv,
                    )
                }
            }.getOrNull() ?: return
        viewing = v
        screen = Screen.Game(v.id)
    }

    /** Копирует выбранную картинку (уменьшенную) как фон разбора. */
    fun saveBackground(uri: android.net.Uri) {
        scope.launch(Dispatchers.IO) {
            val ok = Backgrounds.save(app, uri)
            if (ok) withContext(Dispatchers.Main) { useBackground("custom") }
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null
    private var book: OpeningBook? = null
    private lateinit var store: Store
    private lateinit var app: Context

    fun init(context: Context) {
        if (::store.isInitialized) return
        app = context.applicationContext
        store = Store(app)
        username = store.username
        board = Themes.board(store.boardTheme)
        pieces = Themes.pieceSet(store.pieceSet)
        soundSet = store.soundSet
        background = store.background
        coordinates = store.coordinates
        highlightLast = store.highlightLast
        showArrows = store.showArrows
        animation = store.animation
        connectHidden = store.connectHidden
        puzzleRating = store.puzzleRating
        puzzleStreak = store.puzzleStreak
        Sounds.init(app)
        ChessComApi.cacheDir = java.io.File(app.filesDir, "chesscom").apply { mkdirs() }
        refresh()
        refreshAccount()
        watchNetwork()
    }

    /** Истинно, пока показана копия, сохранённая на телефоне, потому что Chess.com недоступен. */
    var offline by mutableStateOf(false)
        private set

    /** Когда телефон снова онлайн после показа сохранённых данных, загружаем свежую копию. */
    private fun watchNetwork() {
        val cm = app.getSystemService(android.net.ConnectivityManager::class.java) ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(
                object : android.net.ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: android.net.Network) {
                        if (offline || accountError != null) scope.launch { refreshAccount() }
                    }
                },
            )
        }
    }

    /**
     * Перезагружает ваш профиль, рейтинги и последние партии через публичный API Chess.com.
     * Сохранённое в прошлый раз показывается сразу, а свежая копия тихо заменяет его по
     * готовности; индикатор загрузки виден, только если показывать пока нечего или вы потянули для обновления.
     */
    fun refreshAccount(pulled: Boolean = false) {
        val u = username ?: return
        scope.launch {
            if (profile == null) {
                runCatching {
                    ChessComApi.profile(u, savedOnly = true)?.let { profile = it }
                    ChessComApi.recentGames(u, archiveMonths, savedOnly = true).takeIf { it.isNotEmpty() }?.let { archive = it }
                }
            }
            accountBusy = pulled || profile == null
            accountError = null
            try {
                profile = ChessComApi.profile(u) ?: run {
                    accountError = "На Chess.com нет игрока с именем $u."
                    null
                }
                archive = ChessComApi.recentGames(u, archiveMonths)
                offline = ChessComApi.offline
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                accountError = "Не удалось связаться с Chess.com. Потяните вниз, чтобы повторить."
            } finally {
                accountBusy = false
            }
        }
    }

    /** Сколько месяцев архива загружено; «Показать ещё» добавляет к ним. */
    private var archiveMonths = 2
    var loadingMore by mutableStateOf(false)
        private set

    fun loadMore() {
        val u = username ?: return
        if (loadingMore) return
        archiveMonths += 3
        scope.launch {
            loadingMore = true
            try {
                archive = ChessComApi.recentGames(u, archiveMonths)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                accountError = "Не удалось связаться с Chess.com."
            } finally {
                loadingMore = false
            }
        }
    }

    /** Подключает аккаунт Chess.com по имени пользователя (сначала проверяется на Chess.com). */
    fun connect(name: String) {
        val u = name.trim().removePrefix("@")
        if (u.isEmpty()) return
        scope.launch {
            accountBusy = true
            accountError = null
            val p = runCatching { ChessComApi.profile(u) }.getOrNull()
            accountBusy = false
            if (p == null) {
                accountError = "Не удалось найти $u на Chess.com."
            } else {
                store.username = p.username
                username = p.username
                profile = p
                refreshAccount()
            }
        }
    }

    /**
     * Отключает выбранный аккаунт и всё, что с ним связано: сохранённые разборы и копии
     * данных Chess.com. После этого на главной снова предлагается выбрать аккаунт.
     */
    fun disconnect() {
        store.username = null
        username = null
        profile = null
        archive = emptyList()
        offline = false
        opened = null
        synchronized(reviews) { reviews.clear() }
        hideConnect(false)
        scope.launch(Dispatchers.IO) {
            store.list().forEach { store.delete(it.id) }
            ChessComApi.clearSaved()
            history = emptyList()
        }
    }

    /** Разбирает партию, только что сыгранную на телефоне (против бота); она попадает в вашу историю. */
    fun reviewPlayed(
        game: Game,
        meWhite: Boolean,
        bot: String,
    ) {
        val me = Player(username ?: "Вы", profile?.rapid, false, profile?.avatar)
        val them = Player(bot, null, true, null)
        val f =
            FetchedGame(
                game,
                if (meWhite) me else them,
                if (meWhite) them else me,
                "local" + System.currentTimeMillis(),
                "computer",
            )
        start { analyse(f, meWhite) }
    }

    /** Разбирает партию из архива (если она уже разобрана, открывает сразу). */
    fun reviewArchived(g: ArchiveGame) {
        store.load(g.id)?.let {
            open(it)
            return
        }
        start {
            val game = Pgn.parse(g.pgn)
            val me = username.orEmpty()
            val (wa, ba) = withContext(Dispatchers.IO) { ChessComApi.avatar(g.white) to ChessComApi.avatar(g.black) }
            val fetched =
                FetchedGame(
                    game,
                    Player(g.white, g.whiteRating, false, wa),
                    Player(g.black, g.blackRating, false, ba),
                    g.id.substringAfter('-'),
                    g.id.substringBefore('-'),
                )
            analyse(fetched, !g.black.equals(me, true))
        }
    }

    val depth: Int get() = store.depth

    fun setDepth(d: Int) {
        store.depth = d
    }

    fun refresh() {
        scope.launch { history = store.list() }
    }

    private suspend fun book(): OpeningBook =
        book ?: withContext(Dispatchers.IO) {
            OpeningBook.parse(
                app.assets
                    .open("openings.tsv")
                    .bufferedReader()
                    .use { it.readText() },
            )
        }.also { book = it }

    /** Присланный или вставленный текст: ссылка Chess.com или PGN. */
    fun handleText(text: String) {
        val ref = ChessCom.find(text)
        val member = ChessComApi.findMember(text)
        when {
            ref == null && member != null -> {
                screen = Screen.Home
                connect(member)
            }
            ref != null ->
                start {
                    screen = Screen.Loading("Загружаем партию с Chess.com…")
                    val fetched = ChessCom.fetch(ref)
                    chooseSide(fetched, text)
                }
            Pgn.looksLikePgn(text) ->
                start {
                    val game = Pgn.parse(text)
                    val fetched =
                        FetchedGame(
                            game,
                            Player(game.white, game.headers["WhiteElo"]?.toIntOrNull(), false, null),
                            Player(game.black, game.headers["BlackElo"]?.toIntOrNull(), false, null),
                            "pgn-" + Integer.toHexString(game.toPgn().hashCode()),
                            "pgn",
                        )
                    chooseSide(fetched, text)
                }
            else -> screen = Screen.Failed("Это не похоже на ссылку на партию Chess.com или PGN.")
        }
    }

    private suspend fun chooseSide(
        f: FetchedGame,
        shared: String,
    ) {
        val known = store.username
        if (known != null && !f.white.name.equals(known, true) && !f.black.name.equals(known, true)) {
            // Чужая партия: разбираем со стороны белых и ничего не сохраняем.
            analyse(f, meWhite = true, keep = false)
            return
        }
        val past = withContext(Dispatchers.IO) { store.list() }
        val meWhite = whoAmI(f, shared, store.username, past.map { it.white.name to it.black.name })
        if (meWhite == null) {
            screen = Screen.PickSide(f)
        } else if (store.username == null) {
            // Спрашиваем, прежде чем подключать чей-либо аккаунт.
            screen = Screen.ConfirmMe(f, meWhite)
        } else {
            analyse(f, meWhite)
        }
    }

    /**
     * За какую сторону играл тот, кто прислал партию, без вопросов: по ранее известному имени,
     * по человеку против бота, по сопернику, названному в тексте «Поделиться» Chess.com
     * («I Beat Aerial Powers!»), либо по единственному имени, общему для всех прошлых партий.
     * Null, если ничто из этого не помогает.
     */
    fun whoAmI(
        f: FetchedGame,
        shared: String,
        known: String?,
        past: List<Pair<String, String>>,
    ): Boolean? {
        val w = f.white.name
        val b = f.black.name
        if (known != null && w.equals(known, true)) return true
        if (known != null && b.equals(known, true)) return false
        if (f.black.computer && !f.white.computer) return true
        if (f.white.computer && !f.black.computer) return false
        // Текст «Поделиться»: назван соперник, а вы — нет.
        val text = norm(shared.replace(Regex("""https?://\S+"""), " "))
        val saysW = norm(w).let { it.length >= 3 && text.contains(it) }
        val saysB = norm(b).let { it.length >= 3 && text.contains(it) }
        if (saysB && !saysW) return true
        if (saysW && !saysB) return false
        // История: вы — единственный игрок, который есть в каждой партии.
        if (past.isNotEmpty()) {
            val common =
                past
                    .map { setOf(it.first.lowercase(), it.second.lowercase()) }
                    .reduce { acc, s -> acc intersect s }
            val inW = w.lowercase() in common
            val inB = b.lowercase() in common
            if (inW && !inB) return true
            if (inB && !inW) return false
        }
        return null
    }

    /** Добавляет аватары, которых нет в данных партии Chess.com, из публичного профиля каждого игрока. */
    private suspend fun withAvatars(f: FetchedGame): FetchedGame {
        suspend fun pic(p: Player) = if (p.avatar != null) p else p.copy(avatar = runCatching { ChessComApi.avatar(p.name) }.getOrNull())
        return f.copy(white = pic(f.white), black = pic(f.black))
    }

    /** Нижний регистр, только буквы и цифры: «Aerial-Powers-BOT» и «Aerial Powers» дают «aerialpowers…». */
    private fun norm(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** Разбирает партию со стороны игрока за [white], не подключая его аккаунт. */
    fun reviewWithoutConnecting(
        f: FetchedGame,
        white: Boolean,
    ) {
        start { analyse(f, white) }
    }

    /** Не ваша партия: разбираем со стороны белых и ничего не сохраняем. */
    fun reviewAsGuest(f: FetchedGame) {
        start { analyse(f, meWhite = true, keep = false) }
    }

    fun pickSide(
        f: FetchedGame,
        white: Boolean,
    ) {
        store.username = if (white) f.white.name else f.black.name
        username = store.username
        refreshAccount()
        start { analyse(f, white) }
    }

    /**
     * Анализирует [f]. Ваши партии ([keep]) сохраняются в историю; чужая партия
     * хранится, только пока вы её смотрите.
     */
    private suspend fun analyse(
        fetched: FetchedGame,
        meWhite: Boolean,
        keep: Boolean = true,
        fresh: Boolean = false,
    ) {
        val id = "${fetched.kind}-${fetched.id}"
        val depth = store.depth
        store.load(id)?.takeIf { !fresh && it.depth >= depth }?.let {
            open(it)
            return
        }
        val f = withAvatars(fetched)
        val positions = f.game.positions()
        screen = Screen.Analysing(f.white.name, f.black.name, 0, positions.size)
        val evals = ArrayList<PositionEval>(positions.size)
        val engine = Stockfish.start(app)
        try {
            engine.newGame()
            withContext(Dispatchers.IO) {
                for ((i, p) in positions.withIndex()) {
                    ensureActive()
                    val over = p.legalMoves().isEmpty()
                    evals.add(if (over) PositionEval(emptyList()) else engine.analyse(p.fen(), depth))
                    screen = Screen.Analysing(f.white.name, f.black.name, i + 1, positions.size, p.fen())
                }
            }
        } finally {
            withContext(Dispatchers.IO) { engine.close() }
        }
        val review = Classifier.review(f.game, evals, book())
        val saved =
            SavedGame(
                id,
                f.game,
                f.white,
                f.black,
                meWhite,
                depth,
                evals,
                System.currentTimeMillis(),
                review.accuracyWhite,
                review.accuracyBlack,
            )
        if (keep) {
            synchronized(reviews) { reviews[id + "@" + saved.savedAt] = review }
            withContext(Dispatchers.IO) { store.save(saved) }
            refresh()
        }
        opened = Opened(saved, review)
        screen = Screen.Summary(id)
    }

    /** Разборы, уже посчитанные за этот сеанс, по партии и времени сохранения. */
    private val reviews = HashMap<String, Review>()

    /** Разбор сохранённой партии: считается один раз и затем переиспользуется. */
    suspend fun reviewOf(saved: SavedGame): Review {
        val k = saved.id + "@" + saved.savedAt
        synchronized(reviews) { reviews[k] }?.let { return it }
        val b = book()
        val r = withContext(Dispatchers.Default) { Classifier.review(saved.game, saved.evals, b) }
        synchronized(reviews) { reviews[k] = r }
        return r
    }

    fun open(saved: SavedGame) {
        scope.launch {
            val review = reviewOf(saved)
            opened = Opened(saved, review)
            screen = Screen.Summary(saved.id)
            // Партии, сохранённые до появления аватаров: загружаем их один раз и сохраняем вместе с партией.
            if (saved.white.avatar == null || saved.black.avatar == null) {
                val f = withAvatars(FetchedGame(saved.game, saved.white, saved.black, "", ""))
                if (f.white.avatar != saved.white.avatar || f.black.avatar != saved.black.avatar) {
                    val s = saved.copy(white = f.white, black = f.black)
                    if (opened?.saved?.id == s.id) opened = opened?.copy(saved = s)
                    withContext(Dispatchers.IO) { store.save(s) }
                    refresh()
                }
            }
        }
    }

    /** Меняет, какая сторона считается «вами», в открытом разборе. */
    fun flipMe() {
        val o = opened ?: return
        val s = o.saved.copy(meWhite = !o.saved.meWhite)
        opened = o.copy(saved = s)
        scope.launch(Dispatchers.IO) { store.save(s) }
    }

    fun delete(id: String) {
        scope.launch(Dispatchers.IO) {
            store.delete(id)
            history = store.list()
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        screen = Screen.Home
    }

    private fun start(block: suspend () -> Unit) {
        job?.cancel()
        job =
            scope.launch {
                try {
                    block()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    screen = Screen.Failed(e.message ?: e.javaClass.simpleName)
                }
            }
    }

    /** Заново анализирует открытую партию на текущей глубине (например, после выбора «Глубокий»). */
    fun reanalyse() {
        opened?.let { reanalyse(it.saved) }
    }

    /**
     * Заново анализирует сохранённую партию с нуля на текущей глубине. Старый разбор остаётся
     * сохранённым, пока его не заменит новый, поэтому отмена на полпути ничего не теряет.
     */
    fun reanalyse(saved: SavedGame) {
        val g: Game = saved.game
        val f = FetchedGame(g, saved.white, saved.black, saved.id.substringAfter('-'), saved.id.substringBefore('-'))
        start {
            val known = username
            val mine = known == null || f.white.name.equals(known, true) || f.black.name.equals(known, true)
            analyse(f, saved.meWhite, keep = mine, fresh = true)
        }
    }
}

/** Завершённая партия в том виде, как она показывается на странице партии. */
data class GameView(
    val id: String,
    val game: Game,
    val white: Player,
    val black: Player,
    val meWhite: Boolean,
    /** Остаток времени на часах после каждого хода, если известен. */
    val clocks: List<String?>,
    /** Причина окончания партии: «by Resignation», «on Time»… (текст от Chess.com). */
    val ending: String?,
    /** Для вас: 1 — победа, 0 — ничья, -1 — поражение. */
    val result: Int?,
    val myRating: Int?,
    val ratingChange: Int?,
    val timeClass: String,
    val archived: ArchiveGame?,
    val saved: SavedGame?,
)
