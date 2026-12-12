package com.dyra.calories

import kotlin.math.roundToInt

/** Приём пищи по времени суток: до 11 завтрак, до 16 обед, до 21 ужин, иначе перекус. */
fun mealForTime(time: String): Int {
    val hour = time.substringBefore(':').toIntOrNull() ?: return Entry.MEAL_SNACK
    return when {
        hour < 11 -> Entry.MEAL_BREAKFAST
        hour < 16 -> Entry.MEAL_LUNCH
        hour < 21 -> Entry.MEAL_DINNER
        else -> Entry.MEAL_SNACK
    }
}

data class Entry(
    val name: String,
    val kcal: Int,
    val time: String,
    val protein: Double = 0.0,
    val fat: Double = 0.0,
    val carbs: Double = 0.0,
    /** Приём пищи: MEAL_BREAKFAST..MEAL_SNACK; по умолчанию — по времени. */
    val meal: Int = mealForTime(time),
    val portion: Store.DishComponent? = null
) {
    companion object {
        const val MEAL_BREAKFAST = 0
        const val MEAL_LUNCH = 1
        const val MEAL_DINNER = 2
        const val MEAL_SNACK = 3
        const val MEAL_COUNT = 4
    }
}

fun Store.DishComponent.toEntry(time: String, meal: Int): Entry {
    val factor = grams / 100.0
    return Entry(
        name = "$name (${fmt(grams)} г)",
        kcal = (kcal100 * factor).roundToInt(),
        time = time,
        protein = round1(protein100 * factor),
        fat = round1(fat100 * factor),
        carbs = round1(carbs100 * factor),
        meal = meal,
        portion = this
    )
}

/** Учитываем и одинаковые строки: если вчера было две, а сегодня одна, добавляем одну. */
fun entriesToRepeat(previous: List<Entry>, current: List<Entry>, meal: Int?): List<Entry> {
    val existing = current.toMutableList()
    return previous.filter { (meal == null || it.meal == meal) && !existing.remove(it) }
}
