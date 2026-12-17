package com.verisonder.sonderchess.core

import kotlin.math.abs
import kotlin.math.pow
import kotlin.random.Random

/**
 * Одна задача из базы задач Lichess (CC0). Как и в Lichess: [fen] — позиция до хода
 * соперника, [moves] начинается с этого хода, а затем вы играете каждый второй ход.
 */
data class OfflinePuzzle(
    val id: String,
    val fen: String,
    val moves: List<Move>,
    val rating: Int,
    val themes: List<String>,
)

/** Задачи, поставляемые с приложением, отсортированные по рейтингу, и способ их выбора и оценки. */
class PuzzleBook(
    val puzzles: List<OfflinePuzzle>,
) {
    /**
     * Ещё не виденная задача с рейтингом около [rating] ([seen] хранит id); окно поиска
     * расширяется, когда близкие задачи заканчиваются.
     */
    fun pick(
        rating: Int,
        seen: Set<String>,
        random: Random = Random.Default,
    ): OfflinePuzzle? {
        for (window in listOf(75, 150, 300, 600, 3000)) {
            val near = puzzles.filter { abs(it.rating - rating) <= window && it.id !in seen }
            if (near.isNotEmpty()) return near[random.nextInt(near.size)]
        }
        return puzzles.randomOrNull(random)
    }

    companion object {
        /** Читает список с разделителем-табуляцией: id, FEN, ходы (UCI), рейтинг, темы. */
        fun parse(text: String): PuzzleBook =
            PuzzleBook(
                text
                    .lineSequence()
                    .mapNotNull { line ->
                        val f = line.split('\t')
                        if (f.size < 4) return@mapNotNull null
                        runCatching {
                            OfflinePuzzle(
                                f[0],
                                f[1],
                                f[2].split(' ').filter { it.isNotBlank() }.map { Move.fromUci(it) },
                                f[3].toInt(),
                                f
                                    .getOrNull(4)
                                    ?.split(' ')
                                    ?.filter { it.isNotBlank() }
                                    .orEmpty(),
                            )
                        }.getOrNull()
                    }.toList(),
            )

        /**
         * Ваш новый рейтинг в задачах: Эло относительно рейтинга задачи. [solved] — решена
         * чисто: без неверных ходов, подсказок и показанного решения. Пока вы новичок, меняется быстрее.
         */
        fun newRating(
            yours: Int,
            puzzle: Int,
            solved: Boolean,
            played: Int,
        ): Int {
            val expected = 1.0 / (1.0 + 10.0.pow((puzzle - yours) / 400.0))
            val k = if (played < 20) 48.0 else 24.0
            return (yours + k * ((if (solved) 1.0 else 0.0) - expected)).toInt().coerceIn(100, 3300)
        }

        /** Короткое название главной идеи задачи по её темам. */
        fun title(themes: List<String>): String {
            val mate = themes.firstOrNull { it.startsWith("mateIn") }?.removePrefix("mateIn")
            if (mate != null) return "Мат в $mate"
            val names =
                linkedMapOf(
                    "fork" to "Вилка",
                    "pin" to "Связка",
                    "skewer" to "Линейный удар",
                    "discoveredAttack" to "Вскрытое нападение",
                    "doubleCheck" to "Двойной шах",
                    "sacrifice" to "Жертва",
                    "deflection" to "Отвлечение",
                    "attraction" to "Завлечение",
                    "hangingPiece" to "Висящая фигура",
                    "trappedPiece" to "Пойманная фигура",
                    "promotion" to "Превращение",
                    "zugzwang" to "Цугцванг",
                    "quietMove" to "Тихий ход",
                    "defensiveMove" to "Защита",
                    "endgame" to "Эндшпиль",
                    "crushing" to "Выиграйте материал",
                    "advantage" to "Получите преимущество",
                    "equality" to "Удержите равновесие",
                )
            return names.entries.firstOrNull { it.key in themes }?.value ?: "Найдите лучший ход"
        }
    }
}
