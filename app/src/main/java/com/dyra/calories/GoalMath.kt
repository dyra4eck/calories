package com.dyra.calories

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Пересчёт дневных целей между режимами экрана целей: граммы БЖУ,
 * калории + доли БЖУ в процентах, калории + белки/жиры в г на кг веса.
 * 1 г белка и углеводов — 4 ккал, 1 г жира — 9 ккал.
 */
object GoalMath {

    const val KCAL_PROTEIN = 4.0
    const val KCAL_FAT = 9.0
    const val KCAL_CARBS = 4.0

    data class Goals(val kcal: Int, val protein: Int, val fat: Int, val carbs: Int)

    /** Граммы → калории считаются из БЖУ, так цели всегда согласованы. */
    fun fromGrams(protein: Double, fat: Double, carbs: Double): Goals? {
        if (protein < 0 || fat < 0 || carbs < 0) return null
        val kcal = protein * KCAL_PROTEIN + fat * KCAL_FAT + carbs * KCAL_CARBS
        if (kcal <= 0) return null
        return Goals(kcal.roundToInt(), protein.roundToInt(), fat.roundToInt(), carbs.roundToInt())
    }

    /** Калории и доли в процентах (в сумме 100) → граммы. */
    fun fromPercents(kcal: Double, protein: Double, fat: Double, carbs: Double): Goals? {
        if (kcal <= 0 || protein < 0 || fat < 0 || carbs < 0) return null
        if (abs(protein + fat + carbs - 100) > 0.5) return null
        return Goals(
            kcal.roundToInt(),
            (kcal * protein / 100 / KCAL_PROTEIN).roundToInt(),
            (kcal * fat / 100 / KCAL_FAT).roundToInt(),
            (kcal * carbs / 100 / KCAL_CARBS).roundToInt()
        )
    }

    /** Калории, белки и жиры на кг веса → углеводы добирают остаток калорий. */
    fun fromPerKg(kcal: Double, weightKg: Double, proteinPerKg: Double, fatPerKg: Double): Goals? {
        if (kcal <= 0 || weightKg <= 0 || proteinPerKg < 0 || fatPerKg < 0) return null
        val protein = proteinPerKg * weightKg
        val fat = fatPerKg * weightKg
        val carbs = (kcal - protein * KCAL_PROTEIN - fat * KCAL_FAT) / KCAL_CARBS
        if (carbs < 0) return null
        return Goals(kcal.roundToInt(), protein.roundToInt(), fat.roundToInt(), carbs.roundToInt())
    }

    /** Доли БЖУ в процентах, в сумме ровно 100 (углеводы — остаток). */
    fun percentsOf(goals: Goals): Triple<Int, Int, Int> {
        val energy = goals.protein * KCAL_PROTEIN + goals.fat * KCAL_FAT + goals.carbs * KCAL_CARBS
        if (energy <= 0) return Triple(30, 30, 40)
        val protein = (goals.protein * KCAL_PROTEIN / energy * 100).roundToInt()
        val fat = (goals.fat * KCAL_FAT / energy * 100).roundToInt()
        return Triple(protein, fat, (100 - protein - fat).coerceAtLeast(0))
    }
}
