package com.dyra.calories

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlin.math.roundToInt

/**
 * Редактор блюда: название, ингредиенты с граммовками и вес готового блюда.
 * По весу готового блюда считается КБЖУ на 100 г — после этого блюдо
 * добавляется в дневник как обычный продукт любой порцией.
 */
class DishEditActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_NAME = "name"

        /** name == null — новое блюдо. */
        fun intent(context: Context, name: String?): Intent =
            Intent(context, DishEditActivity::class.java).putExtra(EXTRA_NAME, name)
    }

    private lateinit var store: Store
    private lateinit var nameInput: EditText
    private lateinit var cookedInput: EditText
    private lateinit var cookedHint: TextView
    private lateinit var totalsText: TextView
    private lateinit var emptyText: TextView
    private val adapter = IngredientAdapter()

    private var originalName: String? = null
    private val components = mutableListOf<Store.DishComponent>()
    private var dirty = false

    private val pickLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            val data = result.data
            if (result.resultCode != Activity.RESULT_OK || data == null) return@registerForActivityResult
            components.add(
                Store.DishComponent(
                    name = data.getStringExtra(AddFoodActivity.RESULT_NAME) ?: return@registerForActivityResult,
                    grams = round1(data.getDoubleExtra(AddFoodActivity.RESULT_GRAMS, 0.0)),
                    kcal100 = data.getDoubleExtra(AddFoodActivity.RESULT_KCAL, 0.0),
                    protein100 = data.getDoubleExtra(AddFoodActivity.RESULT_PROTEIN, 0.0),
                    fat100 = data.getDoubleExtra(AddFoodActivity.RESULT_FAT, 0.0),
                    carbs100 = data.getDoubleExtra(AddFoodActivity.RESULT_CARBS, 0.0)
                )
            )
            dirty = true
            refresh()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_dish_edit)
        store = Store(this)

        nameInput = findViewById(R.id.dishName)
        cookedInput = findViewById(R.id.dishCooked)
        cookedHint = findViewById(R.id.dishCookedHint)
        totalsText = findViewById(R.id.dishTotals)
        emptyText = findViewById(R.id.dishEmpty)

        originalName = intent.getStringExtra(EXTRA_NAME)
        originalName?.let { name ->
            nameInput.setText(name)
            components.addAll(store.dishComponents(name))
            val cooked = store.dishCookedGrams(name)
            if (cooked > 0) cookedInput.setText(fmt(cooked))
        }
        findViewById<TextView>(R.id.dishTitle).setText(
            if (originalName == null) R.string.dish_create_title else R.string.dish_edit_title
        )

        val list = findViewById<RecyclerView>(R.id.dishIngredients)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter

        findViewById<ImageButton>(R.id.dishBack).setOnClickListener { leave() }
        findViewById<View>(R.id.dishSave).setOnClickListener { save() }
        findViewById<View>(R.id.dishAddIngredient).setOnClickListener {
            pickLauncher.launch(AddFoodActivity.pickIntent(this))
        }
        val deleteButton = findViewById<ImageButton>(R.id.dishDelete)
        deleteButton.visibility = if (originalName == null) View.GONE else View.VISIBLE
        deleteButton.setOnClickListener { confirmDelete() }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                dirty = true
                refresh()
            }
        }
        nameInput.addTextChangedListener(watcher)
        cookedInput.addTextChangedListener(watcher)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() = leave()
        })

        refresh()
        dirty = false
    }

    private fun refresh() {
        adapter.notifyDataSetChanged()
        emptyText.visibility = if (components.isEmpty()) View.VISIBLE else View.GONE

        val raw = components.sumOf { it.grams }
        fun total(value: (Store.DishComponent) -> Double) =
            components.sumOf { value(it) * it.grams / 100.0 }
        val kcal = total { it.kcal100 }
        val protein = total { it.protein100 }
        val fat = total { it.fat100 }
        val carbs = total { it.carbs100 }

        cookedHint.text = getString(R.string.dish_cooked_hint, fmt(round1(raw)))
        val cooked = parseNum(cookedInput.text.toString())?.takeIf { it > 0 }
        val base = cooked ?: raw
        totalsText.text = if (base <= 0) {
            getString(R.string.dish_totals_empty)
        } else {
            getString(
                R.string.dish_totals_full,
                kcal.roundToInt(),
                fmt(round1(protein)),
                fmt(round1(fat)),
                fmt(round1(carbs)),
                fmt(round1(base)),
                fmt(round1(kcal * 100 / base)),
                fmt(round1(protein * 100 / base)),
                fmt(round1(fat * 100 / base)),
                fmt(round1(carbs * 100 / base))
            )
        }
    }

    private fun editGrams(index: Int) {
        val component = components.getOrNull(index) ?: return
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(fmt(component.grams))
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle(component.name)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                val grams = parseNum(input.text.toString())
                if (grams == null || grams <= 0) {
                    Toast.makeText(this, R.string.enter_grams, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                components[index] = component.copy(grams = round1(grams))
                dirty = true
                refresh()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun save() {
        val name = nameInput.text.toString().trim()
        if (name.isEmpty()) {
            Toast.makeText(this, R.string.name_required, Toast.LENGTH_SHORT).show()
            return
        }
        if (components.isEmpty()) {
            Toast.makeText(this, R.string.dish_no_ingredients, Toast.LENGTH_SHORT).show()
            return
        }
        if (name != originalName && name in store.dishNames()) {
            Toast.makeText(this, R.string.dish_name_taken, Toast.LENGTH_SHORT).show()
            return
        }
        originalName?.takeIf { it != name }?.let { store.deleteDish(it) }
        val cooked = parseNum(cookedInput.text.toString())?.takeIf { it > 0 } ?: 0.0
        store.saveDish(name, components, round1(cooked))
        Toast.makeText(this, R.string.dish_saved, Toast.LENGTH_SHORT).show()
        finish()
    }

    private fun confirmDelete() {
        val name = originalName ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.dish_delete_title)
            .setMessage(name)
            .setPositiveButton(R.string.delete) { _, _ ->
                store.deleteDish(name)
                Toast.makeText(this, R.string.dish_deleted, Toast.LENGTH_SHORT).show()
                finish()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /** Выход: при несохранённых изменениях — спросить. */
    private fun leave() {
        if (!dirty) {
            finish()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.dish_unsaved_title)
            .setPositiveButton(R.string.save) { _, _ -> save() }
            .setNeutralButton(R.string.dish_discard) { _, _ -> finish() }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private inner class IngredientAdapter : RecyclerView.Adapter<IngredientAdapter.Holder>() {

        inner class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val name: TextView = view.findViewById(R.id.ingredientName)
            val kcal: TextView = view.findViewById(R.id.ingredientKcal)
            val grams: TextView = view.findViewById(R.id.ingredientGrams)
            val remove: ImageButton = view.findViewById(R.id.ingredientRemove)
        }

        override fun getItemCount() = components.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
            LayoutInflater.from(parent.context).inflate(R.layout.item_dish_ingredient, parent, false)
        )

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val component = components[position]
            val factor = component.grams / 100.0
            holder.name.text = component.name
            holder.kcal.text = getString(
                R.string.ingredient_details,
                (component.kcal100 * factor).roundToInt(),
                fmt(round1(component.protein100 * factor)),
                fmt(round1(component.fat100 * factor)),
                fmt(round1(component.carbs100 * factor))
            )
            holder.grams.text = getString(R.string.portion_grams, fmt(component.grams))
            holder.grams.setOnClickListener { editGrams(holder.bindingAdapterPosition) }
            holder.remove.setOnClickListener {
                val index = holder.bindingAdapterPosition
                if (index !in components.indices) return@setOnClickListener
                components.removeAt(index)
                dirty = true
                refresh()
            }
        }
    }
}
