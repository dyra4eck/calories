package com.dyra.calories

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.snackbar.Snackbar
import com.journeyapps.barcodescanner.ScanContract
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/**
 * Экран добавления еды: поиск по всем базам, недавние продукты и блюда,
 * порция в нижней панели. После добавления экран не закрывается —
 * можно сразу добавить следующий продукт в тот же приём пищи.
 */
class AddFoodActivity : AppCompatActivity() {

    companion object {
        private const val EXTRA_DATE = "date"
        private const val EXTRA_MEAL = "meal"
        private const val EXTRA_SCAN = "scan"
        private const val EXTRA_PICK = "pick"

        // Результат режима выбора: продукт (КБЖУ на 100 г) и вес порции
        const val RESULT_NAME = "name"
        const val RESULT_KCAL = "kcal"
        const val RESULT_PROTEIN = "protein"
        const val RESULT_FAT = "fat"
        const val RESULT_CARBS = "carbs"
        const val RESULT_GRAMS = "grams"

        /** meal == null — приём пищи по текущему времени; scan — сразу открыть сканер. */
        fun intent(context: Context, date: LocalDate, meal: Int? = null, scan: Boolean = false): Intent =
            Intent(context, AddFoodActivity::class.java)
                .putExtra(EXTRA_DATE, date.toString())
                .putExtra(EXTRA_MEAL, meal ?: -1)
                .putExtra(EXTRA_SCAN, scan)

        /** Выбрать продукт и вес (для состава блюда) — результат в RESULT_*. */
        fun pickIntent(context: Context): Intent =
            Intent(context, AddFoodActivity::class.java).putExtra(EXTRA_PICK, true)
    }

    private var pickMode = false

    private lateinit var store: Store
    private lateinit var search: FoodSearch
    private lateinit var date: LocalDate
    private var meal = Entry.MEAL_SNACK

    private lateinit var subtitle: TextView
    private lateinit var doneButton: TextView
    private lateinit var searchField: EditText
    private lateinit var tabChips: ChipGroup
    private lateinit var resultsList: RecyclerView
    private lateinit var emptyText: TextView
    private lateinit var adapter: AddFoodAdapter

    private val mealChipIds = intArrayOf(R.id.mealChip0, R.id.mealChip1, R.id.mealChip2, R.id.mealChip3)
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")
    private val dateFormat = DateTimeFormatter.ofPattern("d MMMM", Locale("ru"))

    private val executor = Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var searchToken = 0

    private var addedCount = 0
    private var addedKcal = 0

    private val scanLauncher = registerForActivityResult(ScanContract()) { result ->
        result.contents?.let { onBarcodeScanned(it) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_add_food)

        store = Store(this)
        search = FoodSearch(this)
        pickMode = intent.getBooleanExtra(EXTRA_PICK, false)
        date = intent.getStringExtra(EXTRA_DATE)?.let { LocalDate.parse(it) } ?: LocalDate.now()
        meal = intent.getIntExtra(EXTRA_MEAL, -1).takeIf { it in 0 until Entry.MEAL_COUNT }
            ?: mealForTime(LocalTime.now().format(timeFormat))

        subtitle = findViewById(R.id.addFoodSubtitle)
        doneButton = findViewById(R.id.doneButton)
        searchField = findViewById(R.id.searchField)
        tabChips = findViewById(R.id.tabChips)
        resultsList = findViewById(R.id.resultsList)
        emptyText = findViewById(R.id.addFoodEmpty)

        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }
        doneButton.setOnClickListener { finish() }
        findViewById<ImageButton>(R.id.moreButton).setOnClickListener { showMoreMenu(it) }
        findViewById<ImageButton>(R.id.scanButton).setOnClickListener { startScan() }

        val mealNames = resources.getStringArray(R.array.meals)
        mealChipIds.forEachIndexed { index, id -> findViewById<Chip>(id).text = mealNames[index] }
        val mealChips = findViewById<ChipGroup>(R.id.mealChips)
        mealChips.check(mealChipIds[meal])
        mealChips.setOnCheckedStateChangeListener { _, checkedIds ->
            checkedIds.firstOrNull()?.let { id -> meal = mealChipIds.indexOf(id).coerceAtLeast(0) }
        }

        tabChips.setOnCheckedStateChangeListener { _, _ -> showDefaultList() }

        if (pickMode) {
            findViewById<TextView>(R.id.addFoodTitle).setText(R.string.pick_ingredient_title)
            findViewById<View>(R.id.mealChipsScroll).visibility = View.GONE
            findViewById<View>(R.id.moreButton).visibility = View.GONE
        }

        adapter = AddFoodAdapter(::onRowClicked, ::onRowLongClicked)
        resultsList.layoutManager = LinearLayoutManager(this)
        resultsList.adapter = adapter

        searchField.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = scheduleSearch()
        })

        updateHeader()
        showDefaultList()

        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_SCAN, false)) {
            startScan()
        } else {
            searchField.requestFocus()
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
    }

    override fun onResume() {
        super.onResume()
        // Блюда могли измениться в редакторе
        if (::adapter.isInitialized && searchField.text.isEmpty()) showDefaultList()
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacksAndMessages(null)
        executor.shutdown()
    }

    // ---------- Списки ----------

    private fun updateHeader() {
        val day = if (date == LocalDate.now()) getString(R.string.today) else date.format(dateFormat)
        subtitle.text = if (addedCount > 0) {
            getString(R.string.added_summary, day, addedCount, addedKcal)
        } else {
            day
        }
        doneButton.visibility = if (addedCount > 0) View.VISIBLE else View.GONE
    }

    /** Пустое поле поиска: недавние продукты или блюда. */
    private fun showDefaultList() {
        searchToken++
        tabChips.visibility = View.VISIBLE
        val rows: List<AddFoodAdapter.Row>
        val emptyRes: Int
        if (tabChips.checkedChipId == R.id.tabDishes) {
            val dishes = store.dishNames().mapNotNull { name ->
                store.dishProduct(name)?.let { AddFoodAdapter.Row.Dish(it) }
            }
            rows = if (pickMode) dishes else listOf(AddFoodAdapter.Row.CreateDish) + dishes
            emptyRes = R.string.dishes_empty
        } else {
            rows = store.products()
                .sortedWith(compareByDescending<Product> { it.uses }.thenBy { it.name.lowercase() })
                .map { AddFoodAdapter.Row.Food(it, FoodSearch.Source.MINE) }
            emptyRes = R.string.recent_empty
        }
        adapter.submit(rows)
        emptyText.setText(emptyRes)
        emptyText.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        resultsList.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    /** Поиск с небольшой задержкой, чтобы не искать на каждую букву. */
    private fun scheduleSearch() {
        handler.removeCallbacksAndMessages(null)
        val text = searchField.text.toString().trim()
        if (text.isEmpty()) {
            showDefaultList()
            return
        }
        tabChips.visibility = View.GONE
        val token = ++searchToken
        handler.postDelayed({
            executor.execute {
                val hits = search.search(text, 60)
                handler.post {
                    if (token == searchToken && !isFinishing) showResults(text, hits)
                }
            }
        }, 200)
    }

    private fun showResults(text: String, hits: List<FoodSearch.Hit>) {
        val rows = mutableListOf<AddFoodAdapter.Row>()
        hits.mapTo(rows) { AddFoodAdapter.Row.Food(it.product, it.source) }
        rows.add(AddFoodAdapter.Row.Online(text))
        if (!StoreFoods.isInstalled(this)) rows.add(AddFoodAdapter.Row.DownloadStore)
        adapter.submit(rows)
        emptyText.visibility = View.GONE
        resultsList.visibility = View.VISIBLE
        resultsList.scrollToPosition(0)
    }

    private fun onRowClicked(row: AddFoodAdapter.Row) {
        when (row) {
            is AddFoodAdapter.Row.Food -> showPortion(row.product, isDish = false)
            is AddFoodAdapter.Row.Dish -> showPortion(row.product, isDish = true)
            is AddFoodAdapter.Row.Online ->
                OnlineSearchDialog.runSearch(this, row.query) { product -> saveNewProduct(product) }
            AddFoodAdapter.Row.DownloadStore -> StoreFoodsDialog.show(this)
            AddFoodAdapter.Row.CreateDish -> startActivity(DishEditActivity.intent(this, null))
        }
    }

    /** Долгое нажатие на блюдо — открыть его в редакторе. */
    private fun onRowLongClicked(row: AddFoodAdapter.Row): Boolean {
        if (pickMode || row !is AddFoodAdapter.Row.Dish) return false
        startActivity(DishEditActivity.intent(this, row.product.name))
        return true
    }

    // ---------- Порция ----------

    private fun showPortion(product: Product, isDish: Boolean) {
        val dialog = BottomSheetDialog(this)
        val view = LayoutInflater.from(this).inflate(R.layout.sheet_portion, null)
        dialog.setContentView(view)

        val gramsInput = view.findViewById<EditText>(R.id.portionGrams)
        val result = view.findViewById<TextView>(R.id.portionResult)
        val addButton = view.findViewById<MaterialButton>(R.id.portionAdd)
        if (pickMode) addButton.setText(R.string.pick_ingredient_add)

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
            addPortion(product, grams, isDish)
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

    private fun addPortion(product: Product, grams: Double, isDish: Boolean) {
        if (pickMode) {
            if (!isDish) store.rememberProduct(product, grams)
            setResult(
                RESULT_OK,
                Intent()
                    .putExtra(RESULT_NAME, product.name)
                    .putExtra(RESULT_KCAL, product.kcal100)
                    .putExtra(RESULT_PROTEIN, product.protein100)
                    .putExtra(RESULT_FAT, product.fat100)
                    .putExtra(RESULT_CARBS, product.carbs100)
                    .putExtra(RESULT_GRAMS, grams)
            )
            finish()
            return
        }
        val factor = grams / 100.0
        val entry = Entry(
            name = "${product.name} (${fmt(grams)} г)",
            kcal = (product.kcal100 * factor).roundToInt(),
            time = LocalTime.now().format(timeFormat),
            protein = round1(product.protein100 * factor),
            fat = round1(product.fat100 * factor),
            carbs = round1(product.carbs100 * factor),
            meal = meal
        )
        appendEntries(listOf(entry))
        if (!isDish) store.rememberProduct(product, grams)
        searchField.text.clear()
        if (searchField.text.isEmpty()) showDefaultList()

        Snackbar.make(resultsList, getString(R.string.entry_added, entry.name), Snackbar.LENGTH_LONG)
            .setAction(R.string.undo) { removeEntry(entry) }
            .show()
    }

    private fun appendEntries(added: List<Entry>) {
        val list = store.entriesFor(date)
        list.addAll(added)
        store.save(date, list)
        addedCount += added.size
        addedKcal += added.sumOf { it.kcal }
        updateHeader()
        WidgetProvider.updateAll(this)
    }

    private fun removeEntry(entry: Entry) {
        val list = store.entriesFor(date)
        val index = list.lastIndexOf(entry)
        if (index < 0) return
        list.removeAt(index)
        store.save(date, list)
        addedCount--
        addedKcal -= entry.kcal
        updateHeader()
        WidgetProvider.updateAll(this)
    }

    // ---------- Меню: ручной ввод, вчерашний день, база товаров ----------

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, R.string.manual_entry_option)
        popup.menu.add(0, 2, 1, R.string.copy_yesterday)
        popup.menu.add(0, 3, 2, R.string.menu_store_db)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> showManualEntry()
                2 -> copyYesterday()
                3 -> StoreFoodsDialog.show(this)
            }
            true
        }
        popup.show()
    }

    private fun showManualEntry() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_food, null)
        view.findViewById<TextView>(R.id.foodSubtitle).visibility = View.GONE
        val nameInput = view.findViewById<EditText>(R.id.foodName)
        val kcalInput = view.findViewById<EditText>(R.id.foodKcal)
        val proteinInput = view.findViewById<EditText>(R.id.foodProtein)
        val fatInput = view.findViewById<EditText>(R.id.foodFat)
        val carbsInput = view.findViewById<EditText>(R.id.foodCarbs)

        AlertDialog.Builder(this)
            .setTitle(R.string.detailed_add)
            .setView(view)
            .setPositiveButton(R.string.add_word) { _, _ ->
                val kcal = parseNum(kcalInput.text.toString())
                if (kcal == null || kcal <= 0) {
                    Toast.makeText(this, R.string.enter_kcal, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                appendEntries(
                    listOf(
                        Entry(
                            name = nameInput.text.toString().trim()
                                .ifEmpty { getString(R.string.default_entry_name) },
                            kcal = kcal.roundToInt(),
                            time = LocalTime.now().format(timeFormat),
                            protein = parseNum(proteinInput.text.toString()) ?: 0.0,
                            fat = parseNum(fatInput.text.toString()) ?: 0.0,
                            carbs = parseNum(carbsInput.text.toString()) ?: 0.0,
                            meal = meal
                        )
                    )
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun copyYesterday() {
        val yesterday = store.entriesFor(date.minusDays(1))
        if (yesterday.isEmpty()) {
            Toast.makeText(this, R.string.yesterday_empty, Toast.LENGTH_SHORT).show()
            return
        }
        appendEntries(yesterday)
        Toast.makeText(this, getString(R.string.entries_added, yesterday.size), Toast.LENGTH_SHORT).show()
    }

    // ---------- Штрих-коды и новые продукты ----------

    private fun startScan() {
        scanLauncher.launch(ScanActivity.options())
    }

    /** Сохранить новый продукт в свою базу и сразу спросить порцию. */
    private fun saveNewProduct(product: Product) {
        val products = store.products()
        products.add(product)
        store.saveProducts(products)
        showPortion(product, isDish = false)
    }

    /** Свой продукт → база магазинных товаров → интернет → создать вручную. */
    private fun onBarcodeScanned(code: String) {
        store.products().find { it.barcode == code }?.let {
            showPortion(it, isDish = false)
            return
        }
        StoreFoods.byBarcode(this, code)?.let { found ->
            Toast.makeText(this, R.string.store_found, Toast.LENGTH_SHORT).show()
            ProductDialog.show(this, R.string.add_product, found, code) { saveNewProduct(it) }
            return
        }
        val progress = showProgressDialog(this, R.string.online_lookup_progress)
        FoodFacts.byBarcode(code) { found ->
            if (isFinishing || !progress.isShowing) return@byBarcode
            progress.dismiss()
            if (found != null) {
                Toast.makeText(this, R.string.online_found, Toast.LENGTH_SHORT).show()
                ProductDialog.show(this, R.string.add_product, found, code) { saveNewProduct(it) }
            } else {
                AlertDialog.Builder(this)
                    .setTitle(R.string.barcode_unknown_title)
                    .setMessage(getString(R.string.barcode_unknown_message, code))
                    .setPositiveButton(R.string.add_product) { _, _ ->
                        ProductDialog.show(this, R.string.add_product, null, code) { saveNewProduct(it) }
                    }
                    .setNegativeButton(android.R.string.cancel, null)
                    .show()
            }
        }
    }
}
