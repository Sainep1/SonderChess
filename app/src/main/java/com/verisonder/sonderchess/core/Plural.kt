package com.verisonder.sonderchess.core

/**
 * Выбор формы слова по числу для русского языка.
 * Пример: plural(n, "ход", "хода", "ходов") даёт «1 ход», «2 хода», «5 ходов», «21 ход», «11 ходов».
 */
fun plural(
    n: Int,
    one: String,
    few: String,
    many: String,
): String {
    val a = Math.abs(n) % 100
    val b = a % 10
    return when {
        a in 11..14 -> many
        b == 1 -> one
        b in 2..4 -> few
        else -> many
    }
}

/** Число вместе с правильной формой слова: «3 хода». */
fun countOf(
    n: Int,
    one: String,
    few: String,
    many: String,
) = "$n ${plural(n, one, few, many)}"
