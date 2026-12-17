package com.verisonder.sonderchess.ui

import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.verisonder.sonderchess.core.Game
import com.verisonder.sonderchess.core.Move
import com.verisonder.sonderchess.core.Position
import com.verisonder.sonderchess.engine.Stockfish
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.concurrent.thread

/** Бот: имя, сила (уровень Stockfish или потолок рейтинга), время на размышление и внешний вид. */
data class Bot(
    val name: String,
    val rating: String,
    val skill: Int,
    val elo: Int?,
    val thinkMs: Int,
    val colour: Long,
    val greeting: String,
    /** "robot" (глаза и рот выбирает [style]), "mark" (SR), "engine", "mirror" или "dial". */
    val look: String = "robot",
    val style: Int = 0,
)

val bots =
    listOf(
        Bot("Pebble", "400", 0, null, 80, 0xFF8BC34A, "Привет! Я тоже новичок. Поддадитесь мне?", style = 0),
        Bot("Bolt", "800", 3, null, 150, 0xFFFFB74D, "Бззз! Я знаю, как ходят фигуры. Почти все.", style = 1),
        Bot("Gizmo", "1200", 7, null, 300, 0xFF4FC3F7, "Я прочитал книгу по шахматам. Посмотрим, на что вы способны.", style = 2),
        Bot("Rook-E", "1600", 20, 1600, 500, 0xFFBA68C8, "Бип. Ищу ваши слабые места…", style = 3),
        Bot("Vector", "2000", 20, 2000, 700, 0xFFE57373, "Я редко ошибаюсь. А вы?", style = 4),
        Bot("Titan", "2500", 20, 2500, 900, 0xFF90A4AE, "Мастера меня боятся. Начнём?", style = 5),
        // Создатель. Говорит, что новичок, но играет на полной силе Stockfish и думает дольше всех.
        Bot("SR", "Новичок", 20, null, 2500, 0xFF379ED6, "Не волнуйтесь, я всего лишь новичок. Будьте со мной помягче!", look = "mark"),
    )

/** Сам Stockfish на полной силе. */
val engineBot = Bot("Stockfish", "Полная сила", 20, null, 1200, 0xFF81B64C, "Без пощады. Без ошибок. Удачи.", look = "engine")

/** Что можно выбрать на вкладке «Игра», кроме ботов из [bots]. */
const val ENGINE_PICK = 7
const val BOARD_PICK = 8
const val MIRROR_PICK = 9
const val DIAL_PICK = 10

/**
 * Stockfish с заданным рейтингом. От 1320 и выше используется собственное ограничение рейтинга
 * Stockfish; ниже — уровень мастерства, масштабированный так, что 400 — самая слабая игра.
 */
fun botAt(
    name: String,
    elo: Int,
    colour: Long,
    greeting: String,
    look: String,
): Bot =
    if (elo >= 1320) {
        Bot(name, "$elo", 20, elo.coerceAtMost(3190), (300 + (elo - 1320) / 4).coerceAtMost(900), colour, greeting, look)
    } else {
        val skill = ((elo - 400).coerceAtLeast(0) * 9 / 920).coerceIn(0, 9)
        Bot(name, "$elo", skill, null, 80 + skill * 25, colour, greeting, look)
    }

/** Ваш рейтинг на Chess.com (рапид, иначе блиц, по переписке или пуля) или null, если он неизвестен. */
fun yourRating(): Int? = AppModel.profile?.let { it.rapid ?: it.blitz ?: it.daily ?: it.bullet }

/** Mirror: играет на уровне вашего рейтинга. */
fun mirrorBot(): Bot {
    val r = yourRating()
    return botAt(
        "Mirror",
        r ?: 1200,
        0xFFB0BEC5,
        if (r !=
            null
        ) {
            "Я играю как вы. Мой рейтинг $r, как и ваш. Посмотрим, кто сдастся первым."
        } else {
            "Выберите игрока Chess.com на главном экране, и я сыграю на его уровне. А пока мой рейтинг 1200."
        },
        "mirror",
    )
}

/** Custom: играет на заданном вами рейтинге. */
fun dialBot(elo: Int): Bot = botAt("Custom", elo, 0xFF4DB6AC, "Задайте мне любой рейтинг от 400 до 3000, и я сыграю ровно на нём.", "dial")

/** Соперник для выбора на вкладке «Игра» или null для своей доски. */
fun botFor(pick: Int): Bot? =
    bots.getOrNull(pick) ?: when (pick) {
        ENGINE_PICK -> engineBot
        MIRROR_PICK -> mirrorBot()
        DIAL_PICK -> dialBot(AppModel.dialElo)
        else -> null
    }

/** Партия против бота и цвета, выбранных на вкладке «Игра»; после неё можно сделать разбор. */
@Composable
fun BotScreen() {
    val bot = botFor(AppModel.botLevel) ?: engineBot
    BotGame(bot, AppModel.botWhite) { AppModel.screen = Screen.PlayTab }
}

@Composable
private fun BotGame(
    level: Bot,
    youWhite: Boolean,
    onNewGame: () -> Unit,
) {
    val context = LocalContext.current
    var positions by remember { mutableStateOf(listOf(Position.start())) }
    var moves by remember { mutableStateOf(listOf<Move>()) }
    var engine by remember { mutableStateOf<Stockfish?>(null) }
    var resigned by remember { mutableStateOf(false) }
    var showEnd by remember { mutableStateOf(false) }
    // Просмотр партии назад: показываемая позиция или null для текущей.
    var viewing by remember { mutableStateOf<Int?>(null) }
    var flipped by remember { mutableStateOf(!youWhite) }
    var hint by remember { mutableStateOf<Move?>(null) }
    var options by remember { mutableStateOf(false) }
    var saying by remember { mutableStateOf(level.greeting) }
    val pos = positions.last()
    val draw = drawReason(positions)
    val over = resigned || pos.legalMoves().isEmpty() || draw != null
    val botName = level.name

    LaunchedEffect(Unit) { engine = runCatching { Stockfish.start(context, threads = 1, hashMb = 16) }.getOrNull() }
    DisposableEffect(Unit) { onDispose { engine?.let { e -> thread { runCatching { e.stop() }.also { e.close() } } } } }

    fun play(m: Move) {
        val before = positions.last()
        val mine = before.white == youWhite
        Sounds.play(Sounds.eventFor(before, m))
        val after = before.play(m)
        positions = positions + after
        moves = moves + m
        hint = null
        viewing = null
        saying = botSays(level, before, m, after, mine, moves.size) ?: saying
    }

    // Ход бота.
    LaunchedEffect(positions.size, engine) {
        val e = engine ?: return@LaunchedEffect
        if (over || pos.white == youWhite) return@LaunchedEffect
        delay(250)
        val uci = withContext(Dispatchers.IO) { runCatching { e.bestMove(pos.fen(), level.skill, level.elo, level.thinkMs) }.getOrNull() }
        val m = uci?.let { runCatching { Move.fromUci(it) }.getOrNull() }?.takeIf { it in pos.legalMoves() }
        if (m != null && !resigned) play(m)
    }
    LaunchedEffect(over) {
        if (over) {
            showEnd = true
            saying =
                when {
                    resigned -> "Хорошая партия! Попробуем ещё раз?"
                    draw != null -> "Ничья! Достойно сыграно."
                    pos.white == youWhite -> "Мат! Эта партия за мной."
                    else -> "Вы меня обыграли. Отличная игра!"
                }
        }
    }

    val result =
        when {
            resigned -> -1
            pos.isCheckmate() -> if (pos.white == youWhite) -1 else 1
            pos.legalMoves().isEmpty() || draw != null -> 0
            else -> null
        }

    fun finishedGame(): Game {
        val me = AppModel.username ?: "Вы"
        val score =
            when (result) {
                1 -> if (youWhite) "1-0" else "0-1"
                -1 -> if (youWhite) "0-1" else "1-0"
                else -> "1/2-1/2"
            }
        val how =
            when {
                resigned -> "$botName won by resignation"
                draw != null -> "Game drawn by $draw"
                result == 0 -> "Game drawn by stalemate"
                result == 1 -> "$me won by checkmate"
                else -> "$botName won by checkmate"
            }
        return Game(
            mapOf(
                "Event" to "SonderChess vs $botName",
                "White" to if (youWhite) me else botName,
                "Black" to if (youWhite) botName else me,
                "Result" to score,
                "Termination" to how,
            ),
            Position.START_FEN,
            moves,
        )
    }

    // Подпись итога для карточки: заголовок Termination в PGN остаётся английским.
    fun shownHow(): String {
        val reason =
            when (draw) {
                "repetition" -> "повторению позиции"
                "the 50-move rule" -> "правилу 50 ходов"
                "insufficient material" -> "недостатку материала"
                else -> draw
            }
        return when {
            resigned -> "Вы сдались: победа за $botName"
            draw != null -> "Ничья по $reason"
            result == 0 -> "Ничья: пат"
            result == 1 -> "Мат: вы победили"
            else -> "Мат: победа за $botName"
        }
    }

    val shownPly = viewing ?: moves.size
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopBar("Против: $botName", onBack = { AppModel.screen = Screen.PlayTab })
            Spacer(Modifier.weight(1f))
            // Бот говорит над доской, как тренер в разборе.
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                BotFace(level, 64.dp)
                Spacer(Modifier.width(4.dp))
                Bubble(Modifier.weight(1f)) {
                    androidx.compose.animation.AnimatedContent(
                        saying,
                        transitionSpec = {
                            (
                                androidx.compose.animation.fadeIn(tween(160)) +
                                    androidx.compose.animation.scaleIn(initialScale = 0.94f)
                            ).togetherWith(androidx.compose.animation.fadeOut(tween(100)))
                        },
                        label = "say",
                    ) { line ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(line, style = body(15, FontWeight.Medium, C.bubbleText), modifier = Modifier.weight(1f))
                            if (!over && pos.white != youWhite && viewing == null) ThinkingDots()
                        }
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                InteractiveBoard(
                    position = positions[shownPly],
                    flipped = flipped,
                    last = moves.getOrNull(shownPly - 1),
                    arrows = listOfNotNull(hint),
                    modifier = Modifier.size(maxWidth),
                    enabled = !over && viewing == null && pos.white == youWhite && engine != null,
                    onMove = ::play,
                )
            }
            Spacer(Modifier.weight(1f))
            BotMoves(positions, moves, shownPly) { viewing = if (it >= moves.size) null else it }
            Row(
                Modifier.fillMaxWidth().background(C.bar).padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (over) {
                    ToolButton("Меню", "options") { options = true }
                    GreenButton("Разбор партии", Modifier.weight(1f).padding(horizontal = 8.dp), height = 48.dp) {
                        AppModel.reviewPlayed(finishedGame(), youWhite, botName)
                    }
                    ToolButton("Новая", "retry") { onNewGame() }
                } else {
                    ToolButton("Меню", "options") { options = true }
                    // До второго хода терять нечего: «Выйти» просто закрывает партию.
                    if (moves.size < 2) {
                        ToolButton("Выйти", "flag") { onNewGame() }
                    } else {
                        ToolButton("Сдаться", "flag") { resigned = true }
                    }
                    ToolButton("Подсказка", "hint", enabled = pos.white == youWhite && viewing == null && engine != null) {
                        val e = engine ?: return@ToolButton
                        thread {
                            val uci = runCatching { e.bestMove(pos.fen(), 20, null, 400) }.getOrNull()
                            hint = uci?.let { runCatching { Move.fromUci(it) }.getOrNull() }
                            saying = "Посмотрите на стрелку. Так бы сыграл я."
                        }
                    }
                    // Вернуть ваш последний ход (и ответ бота на него).
                    ToolButton("Отмена", "undo", enabled = moves.isNotEmpty() && pos.white == youWhite) {
                        val back = if (moves.size >= 2) 2 else 1
                        positions = positions.dropLast(back)
                        moves = moves.dropLast(back)
                        viewing = null
                        hint = null
                        saying = "Не торопитесь. Попробуйте другой ход."
                    }
                }
            }
        }

        if (options) {
            BotOptions(
                onFlip = {
                    flipped = !flipped
                    options = false
                },
                onShare = {
                    options = false
                    val send =
                        android.content
                            .Intent(android.content.Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(android.content.Intent.EXTRA_TEXT, finishedGame().toPgn())
                    context.startActivity(android.content.Intent.createChooser(send, "Поделиться партией"))
                },
                onClose = { options = false },
            )
        }

        // Финал: карточка, поднимающаяся над доской, как карточка результата на странице партии.
        androidx.compose.animation.AnimatedVisibility(
            visible = showEnd && result != null,
            enter = androidx.compose.animation.fadeIn(tween(200)),
            exit = androidx.compose.animation.fadeOut(tween(150)),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(Color(0x99000000))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { showEnd = false },
                contentAlignment = Alignment.Center,
            ) {
                val rise =
                    remember {
                        androidx.compose.animation.core
                            .Animatable(0f)
                    }
                LaunchedEffect(Unit) {
                    rise.animateTo(
                        1f,
                        androidx.compose.animation.core
                            .spring(dampingRatio = 0.7f, stiffness = 300f),
                    )
                }
                Column(
                    Modifier
                        .padding(24.dp)
                        .fillMaxWidth()
                        .graphicsLayer {
                            translationY = (1f - rise.value) * 120f
                            alpha = rise.value.coerceIn(0f, 1f)
                        }.clip(RoundedCornerShape(18.dp))
                        .background(C.panel)
                        .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { }
                        .padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        when (result) {
                            1 -> "Вы победили!"
                            -1 -> "Вы проиграли"
                            else -> "Ничья"
                        },
                        style = display(30),
                    )
                    Text(shownHow(), style = body(15, FontWeight.Bold, C.dim))
                    Spacer(Modifier.height(14.dp))
                    PieceDance()
                    Spacer(Modifier.height(16.dp))
                    GreenButton("Разбор партии") {
                        showEnd = false
                        AppModel.reviewPlayed(finishedGame(), youWhite, botName)
                    }
                    Spacer(Modifier.height(8.dp))
                    Row {
                        TextButton(onClick = onNewGame) { Text("Новая партия", style = body(15, FontWeight.Bold, C.dim)) }
                        TextButton(onClick = { showEnd = false }) { Text("К доске", style = body(15, FontWeight.Bold, C.dim)) }
                    }
                }
            }
        }
    }
}

/** Три точки, пульсирующие по очереди, пока бот думает. */
@Composable
private fun ThinkingDots() {
    val t =
        androidx.compose.animation.core
            .rememberInfiniteTransition(label = "dots")
    val p by t.animateFloat(
        0f,
        3f,
        androidx.compose.animation.core
            .infiniteRepeatable(tween(900, easing = androidx.compose.animation.core.LinearEasing)),
        label = "dot",
    )
    Row(verticalAlignment = Alignment.CenterVertically) {
        for (i in 0..2) {
            val on = (p - i).let { if (it < 0) it + 3 else it } < 1f
            Box(
                Modifier
                    .padding(horizontal = 2.dp)
                    .size(7.dp)
                    .graphicsLayer {
                        val k = if (on) 1.25f else 1f
                        scaleX = k
                        scaleY = k
                    }.clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (on) C.text else C.faint),
            )
        }
    }
}

/** Причина ничьей (повторение, правило пятидесяти ходов, недостаток материала) или null, если ничьей нет. */
private fun drawReason(positions: List<Position>): String? {
    val now = positions.last()
    val key =
        now
            .fen()
            .split(' ')
            .take(4)
            .joinToString(" ")
    if (positions.count {
            it
                .fen()
                .split(' ')
                .take(4)
                .joinToString(" ") == key
        } >= 3
    ) {
        return "repetition"
    }
    if ((
            now
                .fen()
                .split(' ')
                .getOrNull(4)
                ?.toIntOrNull() ?: 0
        ) >= 100
    ) {
        return "the 50-move rule"
    }
    val rest = (0 until 64).map { now[it] }.filter { it != 0 && kotlin.math.abs(it) != com.verisonder.sonderchess.core.Piece.KING }
    val minorOnly =
        rest.all {
            kotlin.math.abs(it) == com.verisonder.sonderchess.core.Piece.KNIGHT ||
                kotlin.math.abs(it) == com.verisonder.sonderchess.core.Piece.BISHOP
        }
    if (rest.isEmpty() || (rest.size == 1 && minorOnly)) return "insufficient material"
    return null
}

/** Что бот говорит после хода или null, чтобы оставить прежнюю реплику. */
private fun botSays(
    bot: Bot,
    before: Position,
    m: Move,
    after: Position,
    mine: Boolean,
    n: Int,
): String? {
    fun pick(vararg lines: String) = lines[n % lines.size]
    return when {
        after.legalMoves().isEmpty() -> null
        after.inCheck() && mine -> pick("Ого, шах! Дайте подумать…", "Эй, мой король!", "Шах? Грубо.")
        after.inCheck() -> pick("Шах!", "Ваш король немного нервничает.", "Шах. Ваш ход.")
        before.isCapture(m) && mine -> pick("Эй, она мне была нужна!", "Ай.", "Ловко взяли.", "Она мне всё равно была не нужна.")
        before.isCapture(m) -> pick("Теперь моя!", "Спасибо!", "Хвать.", "Я это заберу.")
        before.isCastle(m) && !mine -> "Безопасность прежде всего."
        n == 1 || n == 2 -> bot.greeting
        else -> null
    }
}

/** Ходы партии в одной центрированной строке со стрелками для перехода вперёд и назад. */
@Composable
private fun BotMoves(
    positions: List<Position>,
    moves: List<Move>,
    ply: Int,
    onPick: (Int) -> Unit,
) {
    val state =
        androidx.compose.foundation.lazy
            .rememberLazyListState()
    LaunchedEffect(ply, moves.size) { if (moves.isNotEmpty()) state.animateScrollToItem(maxOf(0, ply - 3)) }
    Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            "‹",
            style =
                display(
                    30,
                    if (ply >
                        0
                    ) {
                        C.dim
                    } else {
                        C.faint
                    },
                ),
            modifier = Modifier.clickable(enabled = ply > 0) { onPick(ply - 1) }.padding(horizontal = 16.dp),
        )
        androidx.compose.foundation.lazy.LazyRow(
            state = state,
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items(moves.size) { i ->
                val before = positions[i]
                val on = i + 1 == ply
                Text(
                    (if (before.white) "${before.fullmove}. " else "") + before.san(moves[i]),
                    style = body(16, FontWeight.Bold, if (on) C.text else C.dim),
                    modifier =
                        Modifier
                            .padding(horizontal = 2.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (on) C.panel2 else Color.Transparent)
                            .clickable { onPick(i + 1) }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                )
            }
        }
        Text(
            "›",
            style = display(30, if (ply < moves.size) C.dim else C.faint),
            modifier = Modifier.clickable(enabled = ply < moves.size) { onPick(ply + 1) }.padding(horizontal = 16.dp),
        )
    }
}

/** Окно меню: перевернуть доску, поделиться партией. */
@Composable
private fun BotOptions(
    onFlip: () -> Unit,
    onShare: () -> Unit,
    onClose: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0x99000000))
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(24.dp)
                .fillMaxWidth()
                .appear(0, listOf("botoptions", remember { System.nanoTime() }))
                .clip(RoundedCornerShape(14.dp))
                .background(C.panel)
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { },
        ) {
            Row(
                Modifier.fillMaxWidth().background(C.bar).padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Меню", style = body(18, FontWeight.Bold), modifier = Modifier.weight(1f))
                Text("✕", style = body(20, FontWeight.Bold, C.dim), modifier = Modifier.clickable(onClick = onClose).padding(4.dp))
            }
            for ((label, action) in listOf("Перевернуть доску" to onFlip, "Поделиться партией" to onShare)) {
                Text(
                    label,
                    style = body(17, FontWeight.Bold),
                    modifier = Modifier.fillMaxWidth().clickable(onClick = action).padding(horizontal = 18.dp, vertical = 16.dp),
                )
            }
        }
    }
}
