package com.verisonder.sonderchess.core

import kotlin.math.exp

/** Оценки ходов от лучшей к худшей: цвет значка (ARGB) и символ. */
enum class Label(
    val title: String,
    val color: Long,
    val symbol: String,
) {
    Brilliant("Блестящий", 0xFF1BACA6, "!!"),
    Great("Сильный", 0xFF5C8BB0, "!"),
    Best("Лучший", 0xFF81B64C, "★"),
    Excellent("Отличный", 0xFF96BC4B, "✓✓"),
    Good("Хороший", 0xFF95B776, "✓"),
    Book("Дебютный", 0xFFA88865, "B"),
    Inaccuracy("Неточность", 0xFFF7C631, "?!"),
    Mistake("Ошибка", 0xFFFFA459, "?"),
    Miss("Упущение", 0xFFFF7769, "✕"),
    Blunder("Зевок", 0xFFFA412D, "??"),
    ;

    /** Как звучит в предложении: «— блестящий ход», «— ошибка». */
    val phrase: String get() =
        when (this) {
            Brilliant -> "— блестящий ход"
            Great -> "— сильный ход"
            Best -> "— лучший ход"
            Excellent -> "— отличный ход"
            Good -> "— хороший ход"
            Book -> "— дебютный ход"
            Inaccuracy -> "— неточность"
            Mistake -> "— ошибка"
            Miss -> "— упущение"
            Blunder -> "— зевок"
        }

    val good: Boolean get() = ordinal <= Book.ordinal
}

/** Одна линия движка: первый ход (UCI) и оценка со стороны белых. */
data class EngineLine(
    val move: String,
    val cp: Int? = null,
    val mate: Int? = null,
) {
    /** Сотые доли пешки; маты сведены к ±10000 (чем быстрее мат, тем выше оценка). */
    val score: Int get() =
        when {
            mate != null && mate > 0 -> 10000 - mate * 10
            mate != null -> -10000 - mate * 10
            else -> cp ?: 0
        }
}

/** Взгляд движка на одну позицию: лучшая линия первой. Пусто, когда партия окончена. */
data class PositionEval(
    val lines: List<EngineLine>,
    val depth: Int = 0,
)

/**
 * Следующий ход после [ply], на котором стоит остановиться: блестящий, сильный или плохой ход,
 * ответ на него либо первый ход за пределами дебютной книги. Если ничего нет, последний ход.
 */
fun nextKeyMove(
    moves: List<MoveReview>,
    ply: Int,
): Int {
    fun key(l: Label) = l in setOf(Label.Brilliant, Label.Great, Label.Inaccuracy, Label.Mistake, Label.Miss, Label.Blunder)
    for (i in (ply + 1)..moves.lastIndex) {
        if (i == 0 || key(moves[i].label)) return i
        val prev = moves[i - 1].label
        if (key(prev)) return i
        if (prev == Label.Book && moves[i].label != Label.Book) return i
    }
    return moves.lastIndex
}

data class MoveReview(
    val ply: Int,
    val white: Boolean,
    val san: String,
    val uci: String,
    val label: Label,
    /** Лучший ход движка до того, как был сделан этот. */
    val bestUci: String?,
    val bestSan: String?,
    /** Оценка после хода со стороны белых. */
    val evalAfter: EngineLine,
    /** Потеря ожидаемых очков, 0..1. */
    val loss: Double,
    val winBefore: Double,
    val winAfter: Double,
    /** Точность хода 0..100. */
    val accuracy: Double,
    /** Игрок оставил под боем фигуру такой ценности (жертва), иначе 0. */
    val sacrificed: Int,
    /** Для дебютных ходов: название дебюта в этой точке. */
    val opening: String? = null,
)

data class Review(
    val game: Game,
    val moves: List<MoveReview>,
    /** Оценка каждой позиции со стороны белых (moves.size + 1). */
    val evals: List<EngineLine>,
    val accuracyWhite: Double,
    val accuracyBlack: Double,
    val opening: String?,
    val eco: String?,
) {
    fun count(
        white: Boolean,
        label: Label,
    ) = moves.count { it.white == white && it.label == label }

    /** Примерный рейтинг партии по точности (показывается как оценка). */
    fun rating(white: Boolean): Int {
        val a = if (white) accuracyWhite else accuracyBlack
        return (1450.0 + (a - 78.3) * 96.0).toInt().coerceIn(100, 3200) / 50 * 50
    }
}

/** Дебютная книга: ключ доски → (ECO, название). */
class OpeningBook(
    private val map: Map<String, Pair<String, String>>,
) {
    fun lookup(p: Position): Pair<String, String>? = map[p.bookKey()]

    companion object {
        fun parse(tsv: String): OpeningBook {
            val m = HashMap<String, Pair<String, String>>(9000)
            for (line in tsv.lineSequence()) {
                val parts = line.split('\t')
                if (parts.size >= 3) m[parts[0]] = parts[1] to parts[2]
            }
            return OpeningBook(m)
        }

        val EMPTY = OpeningBook(emptyMap())
    }
}

/**
 * Превращает оценки движка в оценки ходов и точность. Кривая и пороги подобраны на реальных
 * партиях по разбору самого Chess.com, поэтому числа близки к ожиданиям игроков.
 */
object Classifier {
    /** Наклон логистической кривой: сотые доли пешки → ожидаемые очки. */
    const val K = 0.0025

    /** Крутизна точности хода (на процентный пункт потерянных ожидаемых очков). */
    const val A = 0.24

    fun win(cp: Int): Double = 1.0 / (1.0 + exp(-K * cp.coerceIn(-2000, 2000)))

    fun moveAccuracy(loss: Double): Double = (103.1668 * exp(-A * loss * 100.0) - 3.1669).coerceIn(0.0, 100.0)

    /** Оценка позиции со стороны белых, включая завершённые. */
    private fun scoreOf(
        p: Position,
        e: PositionEval,
    ): EngineLine =
        when {
            e.lines.isNotEmpty() -> e.lines[0]
            // Сторона, чей ход, получила мат.
            p.isCheckmate() -> EngineLine("", cp = if (p.white) -10000 else 10000)
            else -> EngineLine("", cp = 0)
        }

    fun review(
        game: Game,
        evals: List<PositionEval>,
        book: OpeningBook = OpeningBook.EMPTY,
    ): Review {
        val ps = game.positions()
        require(evals.size == ps.size) { "Нужна одна оценка на каждую позицию" }
        val scores = ps.indices.map { scoreOf(ps[it], evals[it]) }
        val out = ArrayList<MoveReview>(game.moves.size)
        var inBook = true
        var opening: Pair<String, String>? = null
        for (i in game.moves.indices) {
            val before = ps[i]
            val after = ps[i + 1]
            val m = game.moves[i]
            val me = before.white
            val sg = if (me) 1 else -1
            val wb = win(sg * scores[i].score)
            val wa = win(sg * scores[i + 1].score)
            val loss = (wb - wa).coerceAtLeast(0.0)
            val lines = evals[i].lines
            val bestUci = lines.firstOrNull()?.move
            val bestMove = bestUci?.let { runCatching { Move.fromUci(it) }.getOrNull() }
            val bestSan = bestMove?.let { bm -> if (before.legalMoves().contains(bm)) before.san(bm) else null }
            val second = lines.getOrNull(1)?.let { win(sg * it.score) }

            val bookHit = if (inBook) book.lookup(after) else null
            if (bookHit != null) opening = bookHit else inBook = false

            // Жертва: после хода можно выиграть фигуру ценнее той, что взял сам ход, и угроза
            // новая (создана этим ходом либо последним ходом соперника и проигнорирована).
            val took = if (before.isCapture(m)) Piece.value(Math.abs(before[m.to]).let { if (it == 0) Piece.PAWN else it }) else 0
            val hangAfter = if (after.isCheckmate()) 0 else after.hanging(me)
            val hangBefore = before.passTurn().hanging(me)
            val hangPrev = if (i >= 1) ps[i - 1].hanging(me) else 0
            val sac = hangAfter > took && hangAfter >= 2 && (hangAfter > hangBefore || hangAfter > hangPrev)
            val matBefore = before.material(me) - before.material(!me)

            var label =
                when {
                    bookHit != null -> Label.Book
                    m.uci == bestUci || after.isCheckmate() -> Label.Best
                    loss <= 0.02 -> Label.Excellent
                    loss <= 0.05 -> Label.Good
                    loss <= 0.10 -> Label.Inaccuracy
                    loss <= 0.20 -> Label.Mistake
                    else -> Label.Blunder
                }
            if (label != Label.Book) {
                if (loss <= 0.05 && sac && wa >= 0.5 && wb < 0.90) {
                    label = Label.Brilliant
                } else if (label == Label.Best &&
                    second != null &&
                    wb - second >= 0.10 &&
                    wb < 0.90 &&
                    wa > 0.4 &&
                    !(before.isCapture(m) && matBefore < 0)
                ) {
                    label = Label.Great
                } else if (loss >= 0.10 && i >= 1) {
                    // Соперник только что подарил шанс, а этот ход его вернул.
                    val prev = out.last()
                    val winBeforeGift = 1.0 - prev.winBefore
                    if (prev.loss >= 0.10 && Math.abs(wa - winBeforeGift) <= 0.05) label = Label.Miss
                }
            }
            out.add(
                MoveReview(
                    ply = i,
                    white = me,
                    san = before.san(m),
                    uci = m.uci,
                    label = label,
                    bestUci = bestUci,
                    bestSan = bestSan,
                    evalAfter = scores[i + 1],
                    loss = loss,
                    winBefore = wb,
                    winAfter = wa,
                    accuracy = moveAccuracy(loss),
                    sacrificed = if (label == Label.Brilliant) hangAfter else 0,
                    opening = bookHit?.second,
                ),
            )
        }

        fun acc(white: Boolean): Double {
            val list = out.filter { it.white == white }.map { it.accuracy }
            return if (list.isEmpty()) 100.0 else list.average()
        }
        return Review(game, out, scores, acc(true), acc(false), opening?.second, opening?.first)
    }
}
