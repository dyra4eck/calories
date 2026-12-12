package com.dyra.calories

import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import kotlin.math.roundToInt
import android.widget.Spinner
import android.widget.ArrayAdapter

fun AppCompatActivity.showPortionEditor(
    product: Product,
    isDish: Boolean,
    buttonLabel: Int,
    meal: Int? = null,
    onSave: (Double, Int?) -> Unit
) {
    val dialog = BottomSheetDialog(this)
    val view = LayoutInflater.from(this).inflate(R.layout.sheet_portion, null)
    dialog.setContentView(view)

    val gramsInput = view.findViewById<EditText>(R.id.portionGrams)
    val result = view.findViewById<TextView>(R.id.portionResult)
    val addButton = view.findViewById<MaterialButton>(R.id.portionAdd)
    addButton.setText(buttonLabel)
    val mealPicker = view.findViewById<Spinner>(R.id.portionMeal)
    if (meal != null) {
        mealPicker.visibility = View.VISIBLE
        mealPicker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            resources.getStringArray(R.array.meals))
        mealPicker.setSelection(meal)
    }

    view.findViewById<TextView>(R.id.portionName).text = product.name
    view.findViewById<TextView>(R.id.portionPer100).text = getString(
        R.string.product_info,
        fmt(product.kcal100),
        fmt(product.protein100),
        fmt(product.fat100),
        fmt(product.carbs100)
    )

    fun refresh() {
        val grams = parseNum(gramsInput.text.toString())
        if (grams == null || grams <= 0) {
            result.text = ""
            addButton.isEnabled = false
            return
        }
        val factor = grams / 100.0
        result.text = getString(
            R.string.portion_result,
            (product.kcal100 * factor).roundToInt(),
            fmt(round1(product.protein100 * factor)),
            fmt(round1(product.fat100 * factor)),
            fmt(round1(product.carbs100 * factor))
        )
        addButton.isEnabled = true
    }

    val quick = view.findViewById<ChipGroup>(R.id.portionQuick)
    val presets = mutableListOf<Pair<String, Double>>()
    if (isDish) presets.add(getString(R.string.portion_whole_dish, fmt(product.lastGrams)) to product.lastGrams)
    listOf(50.0, 100.0, 150.0, 200.0, 250.0).mapTo(presets) { getString(R.string.portion_grams, fmt(it)) to it }
    for ((label, grams) in presets) {
        quick.addView(Chip(this).apply {
            text = label
            setOnClickListener {
                gramsInput.setText(fmt(grams))
                gramsInput.setSelection(gramsInput.text.length)
            }
        })
    }

    gramsInput.addTextChangedListener(object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) = refresh()
    })
    val defaultGrams = if (product.lastGrams > 0) product.lastGrams else 100.0
    gramsInput.setText(fmt(defaultGrams))
    gramsInput.selectAll()

    fun submit() {
        val grams = parseNum(gramsInput.text.toString()) ?: return
        if (grams <= 0) return
        onSave(grams, meal?.let { mealPicker.selectedItemPosition })
        dialog.dismiss()
    }
    addButton.setOnClickListener { submit() }
    gramsInput.setOnEditorActionListener { _, actionId, _ ->
        if (actionId == EditorInfo.IME_ACTION_DONE) {
            submit()
            true
        } else {
            false
        }
    }

    dialog.window?.setSoftInputMode(
        WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE or
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
    )
    dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED
    dialog.behavior.skipCollapsed = true
    dialog.show()
    gramsInput.requestFocus()
}
