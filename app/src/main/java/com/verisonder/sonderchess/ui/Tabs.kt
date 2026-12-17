package com.verisonder.sonderchess.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.verisonder.sonderchess.BuildConfig
import kotlinx.coroutines.launch

/** Страницы с панелью вкладок внизу. */
fun isTab(s: Screen) = s == Screen.Home || s == Screen.PlayTab || s == Screen.Puzzles || s == Screen.Paste || s == Screen.More

/**
 * Главная, «Задачи» и «Ещё» с панелью вкладок под ними и, на главной, большой кнопкой
 * «Игра» над ней (она открывает доску для анализа).
 */
@Composable
fun TabScaffold(current: Screen) {
    Column(Modifier.fillMaxSize()) {
        Box(Modifier.weight(1f)) {
            // Страницы въезжают со стороны вкладки, к которой вы перешли.
            androidx.compose.animation.AnimatedContent(
                current,
                transitionSpec = {
                    val dir = if (tabIndex(targetState) >= tabIndex(initialState)) 1 else -1
                    (
                        androidx.compose.animation.slideInHorizontally(tween(260)) { w -> dir * w / 4 } +
                            androidx.compose.animation.fadeIn(tween(200))
                    ).togetherWith(
                        androidx.compose.animation.slideOutHorizontally(tween(220)) { w -> -dir * w / 6 } +
                            androidx.compose.animation.fadeOut(tween(150)),
                    )
                },
                label = "tab",
            ) { tab ->
                when (tab) {
                    Screen.PlayTab -> PlayTabScreen()
                    Screen.Puzzles -> PuzzlesScreen()
                    Screen.Paste -> PasteScreen()
                    Screen.More -> MoreScreen()
                    else -> HomeScreen()
                }
            }
        }
        TabBar(current)
    }
}

private val tabOrder = listOf(Screen.Home, Screen.Puzzles, Screen.PlayTab, Screen.Paste, Screen.More)

private fun tabIndex(s: Screen) = tabOrder.indexOf(s).coerceAtLeast(0)

/**
 * Панель внизу. Нажмите вкладку или проведите пальцем по панели: зелёная линия следует
 * за пальцем, и страница переключается на вкладку, под которой она остановилась (короткий свайп сдвигает на одну вкладку).
 */
@Composable
private fun TabBar(current: Screen) {
    val index = tabIndex(current)
    val line =
        remember {
            androidx.compose.animation.core
                .Animatable(index.toFloat())
        }
    val haptics = androidx.compose.ui.platform.LocalHapticFeedback.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var dragging by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(index) {
        if (!dragging) {
            line.animateTo(
                index.toFloat(),
                androidx.compose.animation.core
                    .spring(dampingRatio = 0.7f, stiffness = 500f),
            )
        }
    }
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxWidth().background(C.bar)) {
        val w = maxWidth / tabOrder.size
        val tabPx = with(androidx.compose.ui.platform.LocalDensity.current) { w.toPx() }
        Box(
            Modifier
                .padding(start = w * line.value + w * 0.3f)
                .width(w * 0.4f)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(C.green),
        )
        Row(
            Modifier
                .fillMaxWidth()
                .pointerInput(index) {
                    var dx = 0f
                    var shown = index
                    detectHorizontalDragGestures(
                        onDragStart = {
                            dragging = true
                            dx = 0f
                            shown = index
                        },
                        onDragEnd = {
                            var target = (index + dx / tabPx).let { kotlin.math.round(it).toInt() }
                            if (target == index && kotlin.math.abs(dx) > tabPx * 0.25f) target = index + if (dx > 0) 1 else -1
                            target = target.coerceIn(0, tabOrder.lastIndex)
                            dragging = false
                            scope.launch {
                                line.animateTo(
                                    target.toFloat(),
                                    androidx.compose.animation.core
                                        .spring(dampingRatio = 0.7f, stiffness = 500f),
                                )
                            }
                            if (target != index) AppModel.screen = tabOrder[target]
                        },
                        onDragCancel = {
                            dragging = false
                            scope.launch { line.animateTo(index.toFloat()) }
                        },
                    ) { change, d ->
                        change.consume()
                        dx += d
                        val pos = (index + dx / tabPx).coerceIn(0f, tabOrder.lastIndex.toFloat())
                        scope.launch { line.snapTo(pos) }
                        // Лёгкий отклик каждый раз, когда линия проходит вкладку.
                        val under = kotlin.math.round(pos).toInt()
                        if (under != shown) {
                            shown = under
                            haptics.performHapticFeedback(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove)
                        }
                    }
                }.padding(top = 8.dp, bottom = 6.dp),
        ) {
            // Во время скольжения подсвечивается вкладка под линией.
            val lit = if (dragging) kotlin.math.round(line.value).toInt() else index
            Tab("Главная", "home", lit == 0, Modifier.weight(1f)) { AppModel.screen = Screen.Home }
            Tab("Задачи", "puzzles", lit == 1, Modifier.weight(1f)) { AppModel.screen = Screen.Puzzles }
            Tab("Игра", "play", lit == 2, Modifier.weight(1f)) { AppModel.screen = Screen.PlayTab }
            Tab("Разбор", "paste", lit == 3, Modifier.weight(1f)) { AppModel.screen = Screen.Paste }
            Tab("Ещё", "more", lit == 4, Modifier.weight(1f)) { AppModel.screen = Screen.More }
        }
    }
}

@Composable
private fun Tab(
    label: String,
    icon: String,
    on: Boolean,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val col by animateColorAsState(if (on) C.text else Color(0xFF8B8987), tween(160), label = "tab")
    val pawn = piecePainters()[6 + com.verisonder.sonderchess.core.Piece.PAWN]
    // Значок слегка подпрыгивает, когда выбирают его вкладку.
    val hop =
        remember {
            androidx.compose.animation.core
                .Animatable(1f)
        }
    androidx.compose.runtime.LaunchedEffect(on) {
        if (on) {
            hop.snapTo(0.82f)
            hop.animateTo(
                1f,
                androidx.compose.animation.core
                    .spring(dampingRatio = 0.4f, stiffness = 500f),
            )
        }
    }
    Column(
        modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Canvas(
            Modifier.size(28.dp).graphicsLayer {
                scaleX = hop.value
                scaleY = hop.value
            },
        ) {
            val u = size.width / 24f
            when (icon) {
                "home" -> {
                    // Пешка из вашего набора фигур в цвете вкладки.
                    pawn?.run {
                        draw(
                            size,
                            colorFilter =
                                androidx.compose.ui.graphics.ColorFilter
                                    .tint(col),
                        )
                    }
                }
                "play" -> {
                    // Доска: скруглённая рамка, где закрашена каждая вторая клетка.
                    val frame =
                        androidx.compose.ui.geometry
                            .CornerRadius(2.6f * u)
                    drawRoundRect(col, Offset(3f * u, 3f * u), Size(18f * u, 18f * u), frame, style = Stroke(1.8f * u))
                    val sq = 15f * u / 4f
                    for (r in 0..3) {
                        for (c in 0..3) {
                            if ((r + c) % 2 == 0) drawRect(col, Offset(4.5f * u + c * sq, 4.5f * u + r * sq), Size(sq, sq))
                        }
                    }
                }
                "puzzles" -> {
                    // Деталь пазла под наклоном: скруглённый квадрат с выступом сверху и справа.
                    rotate(-14f) {
                        val p =
                            Path().apply {
                                addRoundRect(
                                    androidx.compose.ui.geometry.RoundRect(
                                        4f * u,
                                        8f * u,
                                        18f * u,
                                        22f * u,
                                        androidx.compose.ui.geometry
                                            .CornerRadius(2.2f * u),
                                    ),
                                )
                                addOval(
                                    androidx.compose.ui.geometry
                                        .Rect(Offset(11f * u, 5.6f * u), 3.3f * u),
                                )
                                addOval(
                                    androidx.compose.ui.geometry
                                        .Rect(Offset(20.4f * u, 15f * u), 3.3f * u),
                                )
                            }
                        drawPath(p, col)
                        // Выемка на левом краю.
                        drawCircle(C.bar, 2.6f * u, Offset(4f * u, 15f * u))
                    }
                }
                "paste" -> {
                    // Закрашенный планшет с более светлым листом.
                    drawRoundRect(
                        col,
                        Offset(4.5f * u, 4f * u),
                        Size(15f * u, 18f * u),
                        androidx.compose.ui.geometry
                            .CornerRadius(2.5f * u),
                    )
                    drawRoundRect(
                        C.bar,
                        Offset(7f * u, 8f * u),
                        Size(10f * u, 11.5f * u),
                        androidx.compose.ui.geometry
                            .CornerRadius(1.2f * u),
                    )
                    drawRoundRect(
                        col,
                        Offset(8.5f * u, 2f * u),
                        Size(7f * u, 4.5f * u),
                        androidx.compose.ui.geometry
                            .CornerRadius(1.5f * u),
                    )
                    for (y in listOf(11.5f, 14.5f)) drawLine(col, Offset(9f * u, y * u), Offset(15f * u, y * u), 1.6f * u, StrokeCap.Round)
                }
                else -> {
                    val st = Stroke(width = 2.6f * u, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    for (y in listOf(6f, 12f, 18f)) drawLine(col, Offset(4f * u, y * u), Offset(20f * u, y * u), st.width, StrokeCap.Round)
                }
            }
        }
        Spacer(Modifier.height(2.dp))
        Text(label, style = body(13, FontWeight.Bold, col))
    }
}

/** Настройки и всё остальное: глубина анализа, тема, статистика, аккаунт, о приложении. */
@Composable
fun MoreScreen() {
    val context = LocalContext.current
    var depth by remember { mutableIntStateOf(AppModel.depth) }
    var confirmDisconnect by remember { mutableStateOf(false) }
    if (confirmDisconnect) {
        AlertDialog(
            onDismissRequest = { confirmDisconnect = false },
            containerColor = C.panel,
            title = { Text("Другой игрок?", style = display(18)) },
            text = {
                Text(
                    "Разобранные партии игрока ${AppModel.username} и сохранённый анализ будут удалены с этого устройства.",
                    style = body(15, color = C.dim),
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmDisconnect = false
                    AppModel.disconnect()
                    AppModel.screen = Screen.Home
                }) { Text("Сменить", style = body(15, FontWeight.Bold, C.dim)) }
            },
            dismissButton = {
                TextButton(
                    onClick = { confirmDisconnect = false },
                ) { Text("Отмена", style = body(15, FontWeight.Bold, C.green)) }
            },
        )
    }
    Column(Modifier.fillMaxSize()) {
        TopBar("Ещё", onBack = null)
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Section("Анализ")
            Text("Глубина", style = body(15, FontWeight.Bold))
            Text("Чем глубже, тем точнее, но медленнее.", style = body(13, color = C.faint))
            Spacer(Modifier.height(8.dp))
            val depths = listOf(12, 16, 20)
            SlidingSegments(listOf("Быстро", "Обычно", "Глубоко"), depths.indexOf(depth).coerceAtLeast(0), track = C.panel, pill = C.panel2) {
                depth = depths[it]
                AppModel.setDepth(depths[it])
            }
            Section("Оформление")
            MoreRow(1, "Тема", "Доска: ${AppModel.board.name} · фигуры: ${AppModel.pieces.name}") { AppModel.screen = Screen.Theme }
            Section("Вы")
            MoreRow(2, "Статистика", "Рейтинги, рекорды и задачи") { AppModel.screen = Screen.Stats() }
            MoreRow(3, "История партий", "Все партии, разобранные и нет") { AppModel.screen = Screen.AllGames }
            if (AppModel.username != null) {
                MoreRow(4, "Другой игрок?", AppModel.username.orEmpty()) { confirmDisconnect = true }
            } else {
                MoreRow(5, "Выбрать игрока", "Показывать на главной профиль, рейтинги и партии игрока Chess.com") {
                    AppModel.hideConnect(false)
                    AppModel.screen = Screen.Home
                }
            }
            Section("О приложении")
            MoreRow(6, "Исходный код", "github.com/Verisonder/SonderChess") {
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Verisonder/SonderChess")))
            }
            Text(
                "SonderChess ${BuildConfig.VERSION_NAME} · GPL-3.0 · Stockfish 17.1",
                style = body(12, color = C.faint),
                modifier = Modifier.padding(top = 16.dp),
            )
            Text(
                "Не связано с Chess.com.",
                style = body(12, FontWeight.Bold, C.error),
                modifier = Modifier.padding(bottom = 16.dp),
            )
        }
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = body(13, FontWeight.Bold, C.faint), modifier = Modifier.padding(top = 22.dp, bottom = 8.dp))
}

@Composable
private fun MoreRow(
    index: Int,
    title: String,
    detail: String,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .appear(index, "more" to index)
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(C.panel)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = body(16, FontWeight.Bold))
            Text(detail, style = body(13, color = if (danger) C.error else C.faint))
        }
        Spacer(Modifier.width(8.dp))
        Text("›", style = body(22, color = C.dim))
    }
}
