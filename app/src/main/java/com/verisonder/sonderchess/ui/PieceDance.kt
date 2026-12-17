package com.verisonder.sonderchess.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import com.verisonder.sonderchess.core.Piece
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.sin

/*
 * Маленькая партия на плитке 3x3 по кругу: фигуры выезжают и берут друг друга,
 * конь прыгает буквой Г, пешка доходит до края и со вспышкой превращается в ферзя.
 * Закрашенные белые фигуры — одна сторона, контурные — другая. Столбцы и строки считаются от
 * левого верхнего угла.
 */

private data class Man(
    val id: Int,
    val kind: Int,
    val solid: Boolean,
    val c: Int,
    val r: Int,
)

private sealed interface Step {
    /** [id] идёт на (c, r), беря всё, что там стоит. */
    data class Go(
        val id: Int,
        val c: Int,
        val r: Int,
    ) : Step

    /** Новая фигура плавно появляется. */
    data class Enter(
        val man: Man,
    ) : Step

    /** [id] превращается в [kind] на стороне [solid] со вспышкой. */
    data class Become(
        val id: Int,
        val kind: Int,
        val solid: Boolean,
    ) : Step
}

private val opening =
    listOf(
        Man(1, Piece.BISHOP, false, 0, 0),
        Man(2, Piece.ROOK, false, 2, 0),
        Man(3, Piece.QUEEN, false, 0, 1),
        Man(4, Piece.ROOK, true, 1, 1),
        Man(5, Piece.PAWN, false, 0, 2),
    )

private val script =
    listOf(
        Step.Go(5, 1, 1), // пешка берёт ладью
        Step.Enter(Man(6, Piece.KNIGHT, true, 2, 2)),
        Step.Go(2, 2, 1),
        Step.Go(6, 0, 1), // конь берёт ферзя
        Step.Go(2, 2, 0),
        Step.Go(6, 2, 0), // и ладью
        Step.Go(5, 0, 0), // пешка берёт слона на последней горизонтали
        Step.Become(5, Piece.QUEEN, true), // и превращается в ферзя
        Step.Enter(Man(7, Piece.BISHOP, true, 2, 2)),
        Step.Go(5, 2, 0), // новый ферзь берёт коня
        Step.Enter(Man(8, Piece.ROOK, true, 1, 2)),
        Step.Go(5, 2, 1),
        Step.Enter(Man(9, Piece.KNIGHT, true, 0, 1)),
        Step.Enter(Man(10, Piece.PAWN, false, 0, 2)),
    )

/** Где кто стоит после первых [n] шагов. */
private fun after(n: Int): List<Man> {
    var men = opening
    for (s in script.take(n)) {
        men =
            when (s) {
                is Step.Go -> {
                    val m = men.first { it.id == s.id }
                    men.filter { it.id != s.id && !(it.c == s.c && it.r == s.r) } + m.copy(c = s.c, r = s.r)
                }
                is Step.Enter -> men + s.man
                is Step.Become -> men.map { if (it.id == s.id) it.copy(kind = s.kind, solid = s.solid) else it }
            }
    }
    return men
}

@Composable
fun PieceDance() {
    val set = AppModel.pieces
    val painters = (Piece.PAWN..Piece.KING).associateWith { painterResource(set.white[it - 1]) }
    // Играет шаг n сценария; после конца плитка плавно возвращается к началу.
    var n by remember { mutableIntStateOf(0) }
    val t = remember { Animatable(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            for (i in 0..script.size) {
                n = i
                t.snapTo(0f)
                val last = i == script.size
                t.animateTo(1f, tween(if (last) 700 else 380, easing = LinearEasing))
                delay(if (last) 250 else 170)
            }
        }
    }
    Canvas(Modifier.size(196.dp, 204.dp)) {
        val w = size.width
        val s = w / 3f
        val corner = CornerRadius(w * 0.1f)
        // Более тёмный край под доской, чтобы она выглядела как плитка.
        drawRoundRect(Color(0xFF3B3A38), cornerRadius = corner)
        clipPath(Path().apply { addRoundRect(RoundRect(0f, 0f, w, w, corner)) }) {
            for (r in 0..2) {
                for (c in 0..2) {
                    drawRect(if ((r + c) % 2 == 0) Color(0xFF5F5E5B) else Color(0xFF4E4D4A), Offset(c * s, r * s), Size(s, s))
                }
            }
            val p = t.value
            if (n == script.size) {
                // Возврат к началу: последняя сцена угасает, а начальная проявляется.
                for (m in after(script.size)) man(painters, m, m.c * s, m.r * s, s, 1f - p)
                for (m in opening) man(painters, m, m.c * s, m.r * s, s, p)
                return@clipPath
            }
            val before = after(n)
            when (val st = script[n]) {
                is Step.Go -> {
                    val mover = before.first { it.id == st.id }
                    val victim = before.firstOrNull { it.c == st.c && it.r == st.r && it.id != st.id }
                    for (m in before) if (m.id != mover.id && m.id != victim?.id) man(painters, m, m.c * s, m.r * s, s, 1f)
                    // Взятая фигура исчезает по мере прихода атакующей.
                    victim?.let { man(painters, it, it.c * s, it.r * s, s, 1f - ((p - 0.55f) / 0.35f).coerceIn(0f, 1f)) }
                    val q = FastOutSlowInEasing.transform(p)
                    val knight = mover.kind == Piece.KNIGHT && abs(st.c - mover.c) + abs(st.r - mover.r) == 3
                    val x = mover.c + (st.c - mover.c) * q
                    val y = mover.r + (st.r - mover.r) * q
                    // Конь перепрыгивает; остальные скользят.
                    val lift = if (knight) sin(Math.PI * q).toFloat() * s * 0.3f else 0f
                    man(painters, mover, x * s, y * s - lift, s, 1f, if (knight) 1f + sin(Math.PI * q).toFloat() * 0.12f else 1f)
                }
                is Step.Enter -> {
                    for (m in before) man(painters, m, m.c * s, m.r * s, s, 1f)
                    val q = FastOutSlowInEasing.transform(p)
                    man(painters, st.man, st.man.c * s, st.man.r * s, s, q, 0.7f + 0.3f * q)
                }
                is Step.Become -> {
                    val m = before.first { it.id == st.id }
                    for (o in before) if (o.id != m.id) man(painters, o, o.c * s, o.r * s, s, 1f)
                    val shown = if (p < 0.45f) m else m.copy(kind = st.kind, solid = st.solid)
                    man(painters, shown, m.c * s, m.r * s, s, 1f)
                    // Белая вспышка, которая разрастается над полем и гаснет.
                    val flash = sin(Math.PI * p).toFloat()
                    drawCircle(
                        Color.White.copy(alpha = flash * 0.95f),
                        radius = s * (0.2f + 0.3f * p),
                        center = Offset(m.c * s + s / 2f, m.r * s + s / 2f),
                    )
                }
            }
        }
    }
}

/** Одна фигура в точке (x, y): закрашенная белая или контурная (белый край, тёмная плитка внутри). */
private fun DrawScope.man(
    painters: Map<Int, Painter>,
    m: Man,
    x: Float,
    y: Float,
    s: Float,
    alpha: Float,
    grow: Float = 1f,
) {
    if (alpha <= 0f) return
    val painter = painters.getValue(m.kind)
    val size = s * 0.78f
    val pad = (s - size) / 2f
    translate(x + pad, y + pad) {
        scale(grow, grow, Offset(size / 2f, size / 2f)) {
            with(painter) {
                draw(Size(size, size), alpha = alpha, colorFilter = ColorFilter.tint(Color.White))
                if (!m.solid) {
                    // Меньшая тёмная копия внутри оставляет белый контур.
                    val inner = 0.8f
                    scale(inner, inner, Offset(size / 2f, size * 0.55f)) {
                        draw(Size(size, size), alpha = alpha, colorFilter = ColorFilter.tint(Color(0xFF55544F)))
                    }
                }
            }
        }
    }
}
