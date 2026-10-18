package com.dyra.calories

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlin.math.roundToInt

/**
 * Экран дневных целей. Три способа задать одно и то же:
 * граммы БЖУ (калории считаются сами), калории + доли БЖУ в процентах,
 * калории + белки и жиры на кг веса (углеводы — остаток).
 */
class GoalsActivity : AppCompatActivity() {

    private class Row(root: View, labelRes: Int) {
        val input: EditText = root.findViewById(R.id.goalRowInput)
        val unit: TextView = root.findViewById(R.id.goalRowUnit)
        val result: TextView = root.findViewById(R.id.goalRowResult)

        init {
            root.findViewById<TextView>(R.id.goalRowLabel).setText(labelRes)
        }

        fun value(): Double? = parseNum(input.text.toString())
    }

    private lateinit var store: Store
    private lateinit var modeChips: ChipGroup
    private lateinit var modeHint: TextView
    private lateinit var kcalRow: View
    private lateinit var kcalInput: EditText
    private lateinit var presetsScroll: View
    private lateinit var protein: Row
    private lateinit var fat: Row
    private lateinit var carbs: Row
    private lateinit var sumText: TextView
    private lateinit var totalText: TextView
    private lateinit var saveButton: TextView

    private var mode = MODE_PERCENT
    private var weight: Double? = null
    /** Заполняем поля из кода — пересчёт на каждое изменение не нужен. */
    private var filling = false
    private var openedCalculator = false

    private val presets = listOf(
        R.string.preset_balanced to Triple(30, 30, 40),
        R.string.preset_high_protein to Triple(40, 30, 30),
        R.string.preset_gain to Triple(25, 25, 50),
        R.string.preset_low_carb to Triple(40, 40, 20),
        R.string.preset_keto to Triple(25, 70, 5)
    )

    companion object {
        const val MODE_GRAMS = 0
        const val MODE_PERCENT = 1
        const val MODE_PER_KG = 2
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_goals)
        store = Store(this)

        modeChips = findViewById(R.id.goalModeChips)
        modeHint = findViewById(R.id.goalModeHint)
        kcalRow = findViewById(R.id.goalKcalRow)
        kcalInput = findViewById(R.id.goalKcalInput)
        presetsScroll = findViewById(R.id.goalPresetsScroll)
        protein = Row(findViewById(R.id.goalProteinRow), R.string.label_protein)
        fat = Row(findViewById(R.id.goalFatRow), R.string.label_fat)
        carbs = Row(findViewById(R.id.goalCarbsRow), R.string.label_carbs)
        sumText = findViewById(R.id.goalSumText)
        totalText = findViewById(R.id.goalTotalText)
        saveButton = findViewById(R.id.goalsSave)

        findViewById<ImageButton>(R.id.goalsBack).setOnClickListener { finish() }
        saveButton.setOnClickListener { save() }
        findViewById<View>(R.id.goalCalcButton).setOnClickListener {
            openedCalculator = true
            startActivity(Intent(this, WeightActivity::class.java))
        }

        val presetGroup = findViewById<ChipGroup>(R.id.goalPresets)
        for ((labelRes, values) in presets) {
            presetGroup.addView(Chip(this).apply {
                text = getString(R.string.preset_label, getString(labelRes), values.first, values.second, values.third)
                setOnClickListener { fillPercents(values) }
            })
        }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!filling) recompute()
            }
        }
        listOf(kcalInput, protein.input, fat.input, carbs.input).forEach { it.addTextChangedListener(watcher) }

        modeChips.setOnCheckedStateChangeListener { _, checked ->
            val newMode = when (checked.firstOrNull()) {
                R.id.goalModeGrams -> MODE_GRAMS
                R.id.goalModePerKg -> MODE_PER_KG
                else -> MODE_PERCENT
            }
            if (newMode != mode) switchMode(newMode, compute() ?: storedGoals())
        }

        loadFromStore()
    }

    override fun onResume() {
        super.onResume()
        // Вернулись из калькулятора — цели могли поменяться
        if (openedCalculator) {
            openedCalculator = false
            loadFromStore()
        }
    }

    private fun storedGoals(): GoalMath.Goals {
        if (store.goalProtein > 0 || store.goalFat > 0 || store.goalCarbs > 0) {
            return GoalMath.Goals(store.goal, store.goalProtein, store.goalFat, store.goalCarbs)
        }
        val (p, f, c) = store.goalPercents
        return GoalMath.fromPercents(store.goal.toDouble(), p.toDouble(), f.toDouble(), c.toDouble())
            ?: GoalMath.Goals(store.goal, 0, 0, 0)
    }

    private fun loadFromStore() {
        weight = store.currentWeight()
        val startMode = store.goalMode.takeIf { it in MODE_GRAMS..MODE_PER_KG } ?: MODE_PERCENT
        switchMode(startMode, storedGoals())
        modeChips.check(
            when (startMode) {
                MODE_GRAMS -> R.id.goalModeGrams
                MODE_PER_KG -> R.id.goalModePerKg
                else -> R.id.goalModePercent
            }
        )
    }

    /** Перейти в режим, перенеся в его поля текущие цели. */
    private fun switchMode(newMode: Int, goals: GoalMath.Goals) {
        mode = newMode
        filling = true
        kcalInput.setText(goals.kcal.toString())
        kcalRow.visibility = if (mode == MODE_GRAMS) View.GONE else View.VISIBLE
        presetsScroll.visibility = if (mode == MODE_PERCENT) View.VISIBLE else View.GONE
        carbs.input.isEnabled = mode != MODE_PER_KG
        when (mode) {
            MODE_GRAMS -> {
                modeHint.setText(R.string.goal_hint_grams)
                listOf(protein, fat, carbs).forEach { it.unit.setText(R.string.grams_short) }
                protein.input.setText(goals.protein.toString())
                fat.input.setText(goals.fat.toString())
                carbs.input.setText(goals.carbs.toString())
            }
            MODE_PERCENT -> {
                modeHint.setText(R.string.goal_hint_percent)
                listOf(protein, fat, carbs).forEach { it.unit.text = "%" }
                val (p, f, c) = GoalMath.percentsOf(goals)
                protein.input.setText(p.toString())
                fat.input.setText(f.toString())
                carbs.input.setText(c.toString())
            }
            MODE_PER_KG -> {
                val w = weight
                modeHint.text = if (w != null) {
                    getString(R.string.goal_hint_per_kg, fmt(w))
                } else {
                    getString(R.string.goal_hint_per_kg_no_weight)
                }
                protein.unit.setText(R.string.per_kg_short)
                fat.unit.setText(R.string.per_kg_short)
                carbs.unit.setText(R.string.grams_short)
                if (w != null) {
                    protein.input.setText(fmt(round1(goals.protein / w)))
                    fat.input.setText(fmt(round1(goals.fat / w)))
                } else {
                    val (p, f) = store.goalPerKg
                    protein.input.setText(fmt(p))
                    fat.input.setText(fmt(f))
                }
                carbs.input.setText("")
            }
        }
        filling = false
        recompute()
    }

    private fun fillPercents(values: Triple<Int, Int, Int>) {
        filling = true
        protein.input.setText(values.first.toString())
        fat.input.setText(values.second.toString())
        carbs.input.setText(values.third.toString())
        filling = false
        recompute()
    }

    /** Цели по текущим полям; null — введено что-то не то. */
    private fun compute(): GoalMath.Goals? {
        val kcal = parseNum(kcalInput.text.toString())
        val p = protein.value()
        val f = fat.value()
        return when (mode) {
            MODE_GRAMS -> {
                val c = carbs.value()
                if (p == null || f == null || c == null) null else GoalMath.fromGrams(p, f, c)
            }
            MODE_PERCENT -> {
                val c = carbs.value()
                if (kcal == null || p == null || f == null || c == null) null
                else GoalMath.fromPercents(kcal, p, f, c)
            }
            else -> {
                val w = weight
                if (kcal == null || p == null || f == null || w == null) null
                else GoalMath.fromPerKg(kcal, w, p, f)
            }
        }
    }

    private fun recompute() {
        val goals = compute()
        sumText.text = ""
        when (mode) {
            MODE_GRAMS -> {
                protein.result.text = macroKcal(protein.value(), GoalMath.KCAL_PROTEIN)
                fat.result.text = macroKcal(fat.value(), GoalMath.KCAL_FAT)
                carbs.result.text = macroKcal(carbs.value(), GoalMath.KCAL_CARBS)
            }
            MODE_PERCENT -> {
                protein.result.text = goals?.let { getString(R.string.goal_eq_grams, it.protein) } ?: ""
                fat.result.text = goals?.let { getString(R.string.goal_eq_grams, it.fat) } ?: ""
                carbs.result.text = goals?.let { getString(R.string.goal_eq_grams, it.carbs) } ?: ""
                val sum = listOf(protein, fat, carbs).sumOf { it.value() ?: 0.0 }
                sumText.text = getString(R.string.goal_sum, fmt(round1(sum)))
                sumText.setTextColor(
                    getColor(if (kotlin.math.abs(sum - 100) <= 0.5) R.color.macro_protein else R.color.macro_over)
                )
            }
            MODE_PER_KG -> {
                protein.result.text = goals?.let { getString(R.string.goal_eq_grams, it.protein) } ?: ""
                fat.result.text = goals?.let { getString(R.string.goal_eq_grams, it.fat) } ?: ""
                carbs.result.setText(R.string.goal_carbs_rest)
                filling = true
                carbs.input.setText(goals?.carbs?.toString() ?: "")
                filling = false
            }
        }

        totalText.text = if (goals != null) {
            getString(R.string.goal_total, goals.kcal, goals.protein, goals.fat, goals.carbs)
        } else {
            getString(
                when {
                    mode == MODE_PER_KG && weight == null -> R.string.goal_error_no_weight
                    mode == MODE_PER_KG -> R.string.goal_error_per_kg
                    mode == MODE_PERCENT -> R.string.goal_error_percent
                    else -> R.string.goal_error_grams
                }
            )
        }
        saveButton.isEnabled = goals != null
        saveButton.alpha = if (goals != null) 1f else 0.4f
    }

    private fun macroKcal(grams: Double?, factor: Double): String =
        grams?.let { getString(R.string.goal_eq_kcal, (it * factor).roundToInt()) } ?: ""

    private fun save() {
        val goals = compute()
        if (goals == null) {
            Toast.makeText(this, totalText.text, Toast.LENGTH_SHORT).show()
            return
        }
        store.goal = goals.kcal
        store.goalProtein = goals.protein
        store.goalFat = goals.fat
        store.goalCarbs = goals.carbs
        store.goalMode = mode
        when (mode) {
            MODE_PERCENT -> store.goalPercents = Triple(
                protein.value()?.roundToInt() ?: 30,
                fat.value()?.roundToInt() ?: 30,
                carbs.value()?.roundToInt() ?: 40
            )
            MODE_PER_KG -> store.goalPerKg = (protein.value() ?: 2.0) to (fat.value() ?: 1.0)
        }
        Toast.makeText(this, R.string.goals_applied, Toast.LENGTH_SHORT).show()
        finish()
    }
}
