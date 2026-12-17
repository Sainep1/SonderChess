package com.verisonder.sonderchess.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.verisonder.sonderchess.core.Piece

private const val ENGINE = ENGINE_PICK
private const val CUSTOM = BOARD_PICK

/**
 * Вкладка «Игра»: выбранный соперник приветствует сверху, ниже сетка ботов, затем
 * Stockfish и своя доска. Выберите цвет и нажмите «Играть».
 */
@Composable
fun PlayTabScreen() {
    var pick by remember { mutableIntStateOf(AppModel.botLevel.coerceIn(0, DIAL_PICK)) }
    var elo by remember { mutableIntStateOf(AppModel.dialElo) }
    var colour by remember { mutableIntStateOf(AppModel.botColour) } // 0 — белые, 1 — случайно, 2 — чёрные
    val bot = if (pick == DIAL_PICK) dialBot(elo) else botFor(pick)
    Column(Modifier.fillMaxSize()) {
        TopBar("Игра", onBack = null)
        // Соперник здоровается.
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            AnimatedContent(pick, transitionSpec = {
                (fadeIn(tween(160)) + scaleIn(initialScale = 0.85f)).togetherWith(fadeOut(tween(100)))
            }, label = "face") { p ->
                val b = if (p == DIAL_PICK) dialBot(elo) else botFor(p)
                if (b != null) BotFace(b, 76.dp) else MiniBoardTile(76.dp)
            }
            Spacer(Modifier.width(4.dp))
            Bubble(Modifier.weight(1f)) {
                AnimatedContent(pick, transitionSpec = { fadeIn(tween(160)).togetherWith(fadeOut(tween(100))) }, label = "hello") { p ->
                    Text(
                        (if (p == DIAL_PICK) dialBot(elo) else botFor(p))?.greeting
                            ?: "Ходите за обе стороны, расставляйте любую позицию и спрашивайте Stockfish.",
                        style = body(15, FontWeight.Medium, C.bubbleText),
                    )
                }
            }
        }
        Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.Bottom) {
            Text(bot?.name ?: "Своя доска", style = display(24))
            Spacer(Modifier.width(10.dp))
            Text(bot?.rating ?: "Анализ", style = body(18, color = C.dim))
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Section2("Боты")
            Grid(bots.size) { i -> Tile(i, pick == i, { pick = i }) { BotFace(bots[i], it) } }
            Section2("Ваш уровень")
            Grid(2) { i ->
                val p = if (i == 0) MIRROR_PICK else DIAL_PICK
                Tile(p, pick == p, { pick = p }) { BotFace(if (i == 0) mirrorBot() else dialBot(elo), it) }
            }
            androidx.compose.animation.AnimatedVisibility(pick == DIAL_PICK) {
                EloDial(elo) { elo = it }
            }
            Section2("Движок")
            Grid(1) { Tile(ENGINE, pick == ENGINE, { pick = ENGINE }) { EngineChip(it) } }
            Section2("Доска")
            Grid(1) { Tile(CUSTOM, pick == CUSTOM, { pick = CUSTOM }) { MiniBoardTile(it) } }
            Spacer(Modifier.height(12.dp))
        }
        // Цвет и кнопка «Играть».
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (pick != CUSTOM) {
                Text("Вы играете", style = body(15, FontWeight.Bold, C.dim), modifier = Modifier.weight(1f))
                for (c in 0..2) ColourBox(c, colour == c) { colour = c }
            } else {
                Text("Ходите за обе стороны", style = body(15, FontWeight.Bold, C.dim))
            }
        }
        Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp)) {
            GreenButton("Играть", height = 56.dp) {
                AppModel.botLevel = pick
                AppModel.botColour = colour
                AppModel.dialElo = elo
                if (pick == CUSTOM) {
                    AppModel.screen = Screen.Play
                } else {
                    AppModel.botWhite =
                        when (colour) {
                            0 -> true
                            2 -> false
                            else -> Math.random() < 0.5
                        }
                    AppModel.screen = Screen.Bot
                }
            }
        }
    }
}

@Composable
private fun Section2(title: String) {
    Text(title, style = body(16, FontWeight.Bold, C.dim), modifier = Modifier.padding(top = 14.dp, bottom = 8.dp))
}

/** Пять плиток в ряду. */
@Composable
private fun Grid(
    count: Int,
    tile: @Composable (Int) -> Unit,
) {
    for (row in 0 until (count + 4) / 5) {
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (c in 0 until 5) {
                val i = row * 5 + c
                Box(Modifier.weight(1f)) { if (i < count) tile(i) }
            }
        }
    }
}

/** Квадратная плитка, которая приподнимается и получает зелёный край при выборе. */
@Composable
private fun Tile(
    key: Int,
    on: Boolean,
    onClick: () -> Unit,
    content: @Composable (Dp) -> Unit,
) {
    val edge by animateColorAsState(if (on) C.green else Color.Transparent, tween(160), label = "edge")
    val lift by animateFloatAsState(if (on) 1.06f else 1f, spring(dampingRatio = 0.5f, stiffness = 500f), label = "lift")
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(1f)
            .appear(key, "playtile" to key)
            .graphicsLayer {
                scaleX = lift
                scaleY = lift
            }.clip(RoundedCornerShape(8.dp))
            .background(C.panel)
            .border(3.dp, edge, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { content(56.dp) }
}

/** Белые, случайно или чёрные: король своего цвета либо квадрат пополам со знаком вопроса. */
@Composable
private fun ColourBox(
    c: Int,
    on: Boolean,
    onClick: () -> Unit,
) {
    val painters = piecePainters()
    val edge by animateColorAsState(if (on) C.green else Color.Transparent, tween(160), label = "cedge")
    Box(
        Modifier
            .padding(start = 8.dp)
            .size(50.dp)
            .clip(RoundedCornerShape(8.dp))
            .border(3.dp, edge, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(44.dp).clip(RoundedCornerShape(6.dp))) {
            when (c) {
                0 -> {
                    drawRect(Color(0xFFE8E6E1))
                    painters[6 + Piece.KING]?.run { draw(size) }
                }
                2 -> {
                    drawRect(Color(0xFF3C3A37))
                    painters[6 - Piece.KING]?.run { draw(size) }
                }
                else -> {
                    drawRect(Color(0xFFE8E6E1), size = Size(size.width / 2f, size.height))
                    drawRect(Color(0xFF3C3A37), Offset(size.width / 2f, 0f), Size(size.width / 2f, size.height))
                }
            }
        }
        if (c == 1) Text("?", style = display(26, Color(0xFF8B8987)))
    }
}

/**
 * Лицо бота: маленький пиксельный робот своего цвета. У каждого бота свои глаза и
 * свой рот, чтобы они были похожи на семью, но не одинаковы.
 */
@Composable
fun BotFace(
    bot: Bot,
    size: Dp,
) {
    when (bot.look) {
        "mark" -> {
            Coach(size)
            return
        }
        "engine" -> {
            EngineChip(size)
            return
        }
    }
    val i = bot.style
    val body = Color(bot.colour)
    val dark = lerp(body, Color.Black, 0.45f)
    val face = Color(0xFF26231F)
    Canvas(Modifier.size(size)) {
        val u = this.size.width / 12f

        fun px(
            x: Float,
            y: Float,
            w: Float = 1f,
            h: Float = 1f,
            c: Color,
        ) = drawRect(c, Offset(x * u, y * u), Size(w * u, h * u))
        // Антенна.
        px(5.5f, 0.6f, 1f, 1.6f, dark)
        drawCircle(lerp(body, Color.White, 0.3f), 0.8f * u, Offset(6f * u, 0.8f * u))
        // Уши, голова и тёмный экран.
        px(0.8f, 4.6f, 1.2f, 3f, dark)
        px(10f, 4.6f, 1.2f, 3f, dark)
        drawRoundRect(dark, Offset(1.6f * u, 2.1f * u), Size(8.8f * u, 8.4f * u), CornerRadius(1.8f * u))
        drawRoundRect(body, Offset(1.9f * u, 2.2f * u), Size(8.2f * u, 7.8f * u), CornerRadius(1.6f * u))
        drawRoundRect(face, Offset(2.8f * u, 3.4f * u), Size(6.4f * u, 4.2f * u), CornerRadius(1f * u))
        val eye = Color.White
        if (bot.look == "mirror") {
            // Зеркало вместо лица: бледный экран с двумя бликами.
            drawRoundRect(Color(0xFFDDE6EA), Offset(2.8f * u, 3.4f * u), Size(6.4f * u, 4.2f * u), CornerRadius(1f * u))
            drawLine(Color.White, Offset(4f * u, 7f * u), Offset(6.4f * u, 3.8f * u), 0.7f * u)
            drawLine(Color.White, Offset(6f * u, 7.2f * u), Offset(7.8f * u, 4.8f * u), 0.4f * u)
            return@Canvas
        }
        if (bot.look == "dial") {
            // Циферблат вместо лица, стрелка стоит на выбранной силе.
            val c = Offset(6f * u, 5.6f * u)
            drawArc(
                eye,
                180f,
                180f,
                false,
                Offset(3.6f * u, 3.6f * u),
                Size(4.8f * u, 4.8f * u),
                style =
                    androidx.compose.ui.graphics.drawscope.Stroke(
                        0.5f * u,
                    ),
            )
            val t = ((bot.rating.toIntOrNull() ?: 1500) - 400) / 2600f
            val a = Math.toRadians(180.0 + 180.0 * t.coerceIn(0f, 1f))
            drawLine(
                Color(0xFFFF5252),
                c,
                Offset(c.x + 2f * u * kotlin.math.cos(a).toFloat(), c.y + 2f * u * kotlin.math.sin(a).toFloat()),
                0.5f * u,
            )
            drawCircle(eye, 0.45f * u, c)
            return@Canvas
        }
        when (i % 3) {
            0 -> { // круглые глаза
                px(4f, 4.4f, 1.3f, 1.6f, eye)
                px(6.7f, 4.4f, 1.3f, 1.6f, eye)
            }
            1 -> { // визор
                px(3.6f, 4.8f, 4.8f, 0.9f, Color(0xFFFF5252))
            }
            else -> { // узкие сосредоточенные глаза
                px(3.8f, 4.9f, 1.6f, 0.7f, eye)
                px(6.6f, 4.9f, 1.6f, 0.7f, eye)
            }
        }
        // Рот: улыбка у лёгких, чем сильнее бот — тем ровнее.
        when {
            i < 2 -> {
                px(4.4f, 6.4f, 0.6f, 0.5f, eye)
                px(5f, 6.8f, 2f, 0.4f, eye)
                px(7f, 6.4f, 0.6f, 0.5f, eye)
            }
            i < 4 -> px(4.6f, 6.6f, 2.8f, 0.4f, eye)
            else -> {
                for (k in 0..3) px(4.3f + k * 0.9f, 6.5f, 0.5f, 0.5f, eye)
            }
        }
        // Заклёпки и корона из болтов у самых сильных.
        px(2.4f, 8.6f, 0.6f, 0.6f, dark)
        px(9f, 8.6f, 0.6f, 0.6f, dark)
        if (i >= 5) for (k in 0..2) drawCircle(Color(0xFFFFD54F), 0.45f * u, Offset((4.6f + k * 1.4f) * u, 9.2f * u))
    }
}

/** Рейтинг бота «Свой»: ползунок от 400 до 3000 с кнопками − и + для точной настройки. */
@Composable
private fun EloDial(
    elo: Int,
    onChange: (Int) -> Unit,
) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(C.panel)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Рейтинг", style = body(15, FontWeight.Bold, C.dim), modifier = Modifier.weight(1f))
            Text(
                "−",
                style = display(22, C.dim),
                modifier = Modifier.clickable { onChange((elo - 50).coerceAtLeast(400)) }.padding(horizontal = 12.dp),
            )
            CountUp(elo, display(22), key = "dial")
            Text(
                "+",
                style = display(22, C.dim),
                modifier = Modifier.clickable { onChange((elo + 50).coerceAtMost(3000)) }.padding(horizontal = 12.dp),
            )
        }
        androidx.compose.material3.Slider(
            value = elo.toFloat(),
            onValueChange = { onChange((it / 50).toInt() * 50) },
            valueRange = 400f..3000f,
            colors =
                androidx.compose.material3.SliderDefaults.colors(
                    thumbColor = C.green,
                    activeTrackColor = C.green,
                    inactiveTrackColor = C.panel2,
                ),
        )
    }
}

/** Stockfish: плашка с надписью «SF». */
@Composable
private fun EngineChip(size: Dp) {
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val u = this.size.width / 12f
            val pin = Color(0xFF8B8987)
            for (k in 0..3) {
                val p = 3f + k * 2f
                drawRect(pin, Offset(p * u, 0.8f * u), Size(0.9f * u, 1.6f * u))
                drawRect(pin, Offset(p * u, 9.6f * u), Size(0.9f * u, 1.6f * u))
                drawRect(pin, Offset(0.8f * u, p * u), Size(1.6f * u, 0.9f * u))
                drawRect(pin, Offset(9.6f * u, p * u), Size(1.6f * u, 0.9f * u))
            }
            drawRoundRect(Color(0xFF3C3A37), Offset(2.2f * u, 2.2f * u), Size(7.6f * u, 7.6f * u), CornerRadius(1.2f * u))
            drawRoundRect(
                C.green,
                Offset(2.2f * u, 2.2f * u),
                Size(7.6f * u, 7.6f * u),
                CornerRadius(1.2f * u),
                style =
                    androidx.compose.ui.graphics.drawscope.Stroke(
                        0.5f * u,
                    ),
            )
        }
        Text("SF", style = display((size.value / 4.4f).toInt(), C.text))
    }
}

/** Своя доска: угол вашей доски 4x4 с конём. */
@Composable
private fun MiniBoardTile(size: Dp) {
    val knight = piecePainters()[6 + Piece.KNIGHT]
    Canvas(Modifier.size(size).clip(RoundedCornerShape(6.dp))) {
        val s = this.size.width / 4f
        for (r in 0..3) {
            for (c in 0..3) {
                drawRect(
                    if ((r + c) % 2 ==
                        0
                    ) {
                        AppModel.board.light
                    } else {
                        AppModel.board.dark
                    },
                    Offset(c * s, r * s),
                    Size(s, s),
                )
            }
        }
        knight?.run {
            translate(s, s) { draw(Size(s * 2f, s * 2f)) }
        }
    }
}
