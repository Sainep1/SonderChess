package com.verisonder.sonderchess.core

/**
 * Слова тренера о ходе: заголовок («Nf3 — отличный ход») и одна короткая строка о том,
 * что сделал ход. [mine] равно true, если ход сыграл тот, кто разбирает партию.
 */
object Explain {
    data class Words(
        val headline: String,
        val line: String,
    )

    fun move(
        review: Review,
        index: Int,
        mine: Boolean,
    ): Words {
        val mr = review.moves[index]
        val ps = review.game.positions()
        val before = ps[index]
        val after = ps[index + 1]
        val m = review.game.moves[index]
        val headline = "${mr.san} ${mr.label.phrase}"
        val you = if (mine) "Вы" else "Соперник"
        val piece = Piece.name(Math.abs(before[m.from]))
        val captured =
            when {
                before[m.to] != 0 -> Piece.nameAcc(Math.abs(before[m.to]))
                before.isCapture(m) -> "пешку"
                else -> null
            }
        val line =
            when (mr.label) {
                Label.Book -> mr.opening?.let { "Известный дебютный ход: $it." } ?: "Известный дебютный ход."
                Label.Brilliant ->
                    if (captured != null) {
                        "$you ${verb(mine, "пожертвовали", "пожертвовал")} материалом намеренно, и это работает. Настоящая жертва."
                    } else {
                        "$you ${verb(mine, "оставили", "оставил")} фигуру под боем намеренно. Движок согласен: позиция держится."
                    }
                Label.Great -> "Единственный ход, сохраняющий преимущество. Остальные хуже."
                Label.Best, Label.Excellent, Label.Good -> goodLine(mr, before, after, m, you, mine, piece, captured)
                Label.Inaccuracy, Label.Mistake, Label.Blunder -> badLine(mr, after)
                Label.Miss -> "${mr.bestSan ?: "Другой ход"} наказал бы за предыдущий ход. Теперь этот шанс упущен."
            }
        return Words(headline, line)
    }

    private fun goodLine(
        mr: MoveReview,
        before: Position,
        after: Position,
        m: Move,
        you: String,
        mine: Boolean,
        piece: String,
        captured: String?,
    ): String {
        val close = if (mr.label == Label.Best) "" else " Близко к лучшему ходу."
        val take = verb(mine, "забираете", "забирает")
        return when {
            after.isCheckmate() -> "Мат. Партия окончена."
            before.isCastle(m) -> "Рокировка: король в безопасности, а ладья вступает в игру.$close"
            m.promo != Piece.NONE -> "Пешка дошла до конца и превращается в ${Piece.nameAcc(m.promo)}.$close"
            captured != null && after.inCheck() -> "$you $take $captured, с шахом.$close"
            captured != null -> "$you $take $captured.$close"
            after.inCheck() -> "Шах! Королю нужно с ним разобраться.$close"
            isDevelopment(before, m) -> "Развитие: ${cap(piece)} выходит к центру.$close"
            Math.abs(before[m.from]) == Piece.PAWN && fileOf(m.to) in 2..5 && before.fullmove <= 12 ->
                "Пешка занимает пространство в центре.$close"
            mr.label == Label.Best -> "Первый выбор движка в этой позиции."
            else -> "Надёжный ход, позиция остаётся здоровой."
        }
    }

    private fun badLine(
        mr: MoveReview,
        after: Position,
    ): String {
        val better = mr.bestSan?.let { "Лучше было $it." } ?: "Был ход получше."
        val hang = if (after.isCheckmate()) 0 else after.hanging(mr.white)
        return when {
            mr.evalAfter.score.let { (if (mr.white) -it else it) >= 9000 } -> "Ход ведёт к вынужденному мату. $better"
            hang >= 3 -> "${cap(hangingName(after, mr.white))} остаётся под боем. $better"
            mr.label == Label.Inaccuracy -> "Не страшно, но преимущество немного ускользает. $better"
            else -> "Это даёт другой стороне большое преимущество. $better"
        }
    }

    /** Форма глагола под подлежащее: «Вы забираете» / «Соперник забирает». */
    private fun verb(
        mine: Boolean,
        you: String,
        other: String,
    ) = if (mine) you else other

    /** Первая буква заглавная. */
    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    private fun hangingName(
        p: Position,
        owner: Boolean,
    ): String {
        var best = 0
        var name = "фигура"
        for (s in 0 until 64) {
            val v = p[s]
            if (v == 0 || (v > 0) != owner) continue
            val t = Math.abs(v)
            if (t == Piece.PAWN || t == Piece.KING) continue
            val g = p.see(s)
            if (g > best) {
                best = g
                name = "${Piece.name(t)} на ${sqName(s)}"
            }
        }
        return name
    }

    private fun isDevelopment(
        before: Position,
        m: Move,
    ): Boolean {
        val t = Math.abs(before[m.from])
        if (t != Piece.KNIGHT && t != Piece.BISHOP) return false
        val home = if (before.white) 0 else 7
        return rankOf(m.from) == home && before.fullmove <= 15
    }

    /** Одна строка для карточки итогов. */
    fun summary(
        review: Review,
        meWhite: Boolean,
    ): String {
        val mine = review.moves.filter { it.white == meWhite }
        val brilliant = mine.count { it.label == Label.Brilliant }
        val blunders = mine.count { it.label == Label.Blunder }
        val acc = if (meWhite) review.accuracyWhite else review.accuracyBlack
        val result = review.game.result
        val won = (result == "1-0" && meWhite) || (result == "0-1" && !meWhite)
        return when {
            brilliant > 0 && won -> "Блестящий ход и победа. Вы были в ударе! Давайте разберём партию."
            brilliant > 0 -> "В этой партии вы нашли блестящий ход. Давайте посмотрим."
            won && blunders == 0 && acc >= 80 -> "Чисто, точно и с победой. Отличная партия!"
            won && blunders > 0 -> "Вы победили, но по пути были промахи. Давайте их найдём."
            won -> "Победа! Посмотрим, где можно было сыграть ещё глаже."
            result == "1/2-1/2" -> "Ничья. Посмотрим, где были шансы на победу."
            blunders > 0 -> "Вернуться из худшей позиции непросто. Посмотрим, где всё переломилось."
            else -> "Упорная борьба. Посмотрим, что решило исход."
        }
    }
}
