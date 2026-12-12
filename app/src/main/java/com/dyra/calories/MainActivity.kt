package com.dyra.calories

import android.Manifest
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.LayoutInflater
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import android.view.HapticFeedbackConstants
import android.widget.Spinner
import androidx.core.view.GravityCompat
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.navigation.NavigationView
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.snackbar.Snackbar
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : AppCompatActivity() {

    private lateinit var store: Store
    private lateinit var adapter: EntryAdapter

    private lateinit var dateText: TextView
    private lateinit var goalText: TextView
    private lateinit var remainingText: TextView
    private lateinit var eatenText: TextView
    private lateinit var proteinBar: LinearProgressIndicator
    private lateinit var fatBar: LinearProgressIndicator
    private lateinit var carbsBar: LinearProgressIndicator
    private lateinit var proteinLabel: TextView
    private lateinit var fatLabel: TextView
    private lateinit var carbsLabel: TextView
    private lateinit var nextDayButton: ImageButton
    private lateinit var drawerLayout: DrawerLayout
    private lateinit var navView: NavigationView
    private lateinit var proteinPerKgText: TextView
    private lateinit var waterText: TextView
    private lateinit var waterChips: ChipGroup
    private lateinit var entryList: RecyclerView

    private var date: LocalDate = LocalDate.now()
    private val entries = mutableListOf<Entry>()

    private val dateFormat = DateTimeFormatter.ofPattern("d MMMM yyyy", Locale("ru"))
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm")

    private val exportLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                contentResolver.openOutputStream(uri)?.use { stream ->
                    stream.write(store.exportJson().toByteArray())
                }
                Toast.makeText(this, R.string.export_done, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, R.string.export_error, Toast.LENGTH_SHORT).show()
            }
        }

    private val csvLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                contentResolver.openOutputStream(uri)?.use { stream ->
                    // BOM, чтобы Excel понял UTF-8
                    stream.write(byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()))
                    stream.write(store.exportCsv().toByteArray())
                }
                Toast.makeText(this, R.string.export_done, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, R.string.export_error, Toast.LENGTH_SHORT).show()
            }
        }

    private val importLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            try {
                val text = contentResolver.openInputStream(uri)?.use { stream ->
                    stream.readBytes().decodeToString()
                } ?: throw IllegalStateException()
                store.importJson(text)
                date = LocalDate.now()
                loadDate()
                Toast.makeText(this, R.string.import_done, Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, R.string.import_error, Toast.LENGTH_SHORT).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        store = Store(this)

        dateText = findViewById(R.id.dateText)
        goalText = findViewById(R.id.goalText)
        remainingText = findViewById(R.id.remainingText)
        eatenText = findViewById(R.id.eatenText)
        proteinBar = findViewById(R.id.proteinBar)
        fatBar = findViewById(R.id.fatBar)
        carbsBar = findViewById(R.id.carbsBar)
        proteinLabel = findViewById(R.id.proteinLabel)
        fatLabel = findViewById(R.id.fatLabel)
        carbsLabel = findViewById(R.id.carbsLabel)
        nextDayButton = findViewById(R.id.nextDayButton)
        drawerLayout = findViewById(R.id.drawerLayout)
        navView = findViewById(R.id.navView)
        proteinPerKgText = findViewById(R.id.proteinPerKgText)
        waterText = findViewById(R.id.waterText)

        setUpDrawer()
        widenDrawerSwipeZone()

        entryList = findViewById(R.id.entryList)
        adapter = EntryAdapter(
            entries,
            onClick = { position -> showEditEntryDialog(position) },
            onLongClick = { position -> confirmDelete(position) },
            onAdd = { meal -> startActivity(AddFoodActivity.intent(this, date, meal)) },
            onMealLongClick = { meal -> saveMealAsDish(meal) }
        )
        entryList.layoutManager = LinearLayoutManager(this)
        entryList.adapter = adapter
        setUpSwipes()

        waterChips = findViewById(R.id.waterChips)
        refreshWaterButtons()
        waterText.setOnLongClickListener {
            it.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            showWaterDialog()
            true
        }

        findViewById<ImageButton>(R.id.prevDayButton).setOnClickListener { shiftDate(-1) }
        nextDayButton.setOnClickListener { shiftDate(1) }
        findViewById<ImageButton>(R.id.menuButton).setOnClickListener {
            drawerLayout.openDrawer(GravityCompat.START)
        }
        findViewById<View>(R.id.addFoodButton).setOnClickListener {
            startActivity(AddFoodActivity.intent(this, date))
        }
        findViewById<ImageButton>(R.id.scanButton).setOnClickListener {
            startActivity(AddFoodActivity.intent(this, date, scan = true))
        }
        goalText.setOnClickListener { startActivity(Intent(this, GoalsActivity::class.java)) }

        loadDate()
        maybeCheckForUpdate()
    }

    override fun onResume() {
        super.onResume()
        // Записи могли добавиться на экране добавления еды, цели — на экране веса
        loadDate()
        refreshReminderMenuItem()
    }

    private fun shiftDate(days: Long) {
        val newDate = date.plusDays(days)
        if (newDate.isAfter(LocalDate.now())) return
        date = newDate
        loadDate()
    }

    /** Свайпы по записям: влево — удалить (с отменой), вправо — изменить. */
    private fun setUpSwipes() {
        val callback = object : ItemTouchHelper.SimpleCallback(
            0,
            ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT
        ) {
            override fun getMovementFlags(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder
            ): Int = if (viewHolder is EntryAdapter.Holder) {
                super.getMovementFlags(recyclerView, viewHolder)
            } else {
                0
            }

            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ) = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val index = adapter.entryIndexAt(viewHolder.bindingAdapterPosition)
                if (index == null) {
                    adapter.rebuild()
                    return
                }
                if (direction == ItemTouchHelper.LEFT) {
                    deleteEntryWithUndo(index)
                } else {
                    // Возвращаем строку на место и открываем редактирование
                    adapter.rebuild()
                    showEditEntryDialog(index)
                }
            }
        }
        ItemTouchHelper(callback).attachToRecyclerView(entryList)
    }

    private fun deleteEntryWithUndo(index: Int) {
        if (index !in entries.indices) return
        val removed = entries.removeAt(index)
        store.save(date, entries)
        adapter.rebuild()
        refreshSummary()
        Snackbar.make(entryList, getString(R.string.entry_deleted, removed.name), Snackbar.LENGTH_LONG)
            .setAction(R.string.undo) {
                entries.add(index.coerceAtMost(entries.size), removed)
                store.save(date, entries)
                adapter.rebuild()
                refreshSummary()
            }
            .show()
    }

    // ---------- Вода ----------

    /** Добавить (или при отмене — убрать) воду; не уходим ниже нуля. */
    private fun addWater(ml: Int) {
        store.setWater(date, (store.waterFor(date) + ml).coerceAtLeast(0))
        refreshWater()
    }

    /** Кнопки воды: нажатие — добавить с возможностью отмены, долгое — изменить. */
    private fun refreshWaterButtons() {
        waterChips.removeAllViews()
        store.waterButtons().forEachIndexed { index, (label, ml) ->
            waterChips.addView(Chip(this).apply {
                text = if (label.isEmpty()) {
                    getString(R.string.water_button_plain, ml)
                } else {
                    getString(R.string.water_button, label, ml)
                }
                setOnClickListener {
                    addWater(ml)
                    Snackbar.make(entryList, getString(R.string.water_added, ml), Snackbar.LENGTH_SHORT)
                        .setAction(R.string.undo) { addWater(-ml) }
                        .show()
                }
                setOnLongClickListener {
                    editWaterButton(index)
                    true
                }
            })
        }
        waterChips.addView(Chip(this).apply {
            text = getString(R.string.water_button_new)
            setOnClickListener { editWaterButton(null) }
        })
    }

    /** index == null — новая кнопка. */
    private fun editWaterButton(index: Int?) {
        val buttons = store.waterButtons().toMutableList()
        val existing = index?.let { buttons.getOrNull(it) }
        val padding = (resources.displayMetrics.density * 20).toInt()
        val labelInput = EditText(this).apply {
            hint = getString(R.string.water_button_label_hint)
            setText(existing?.first ?: "")
        }
        val mlInput = EditText(this).apply {
            hint = getString(R.string.water_button_ml_hint)
            inputType = InputType.TYPE_CLASS_NUMBER
            setText(existing?.second?.toString() ?: "")
        }
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
            addView(labelInput)
            addView(mlInput)
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) R.string.water_button_new_title else R.string.water_button_edit_title)
            .setView(layout)
            .setPositiveButton(R.string.save) { _, _ ->
                val ml = mlInput.text.toString().trim().toIntOrNull()
                if (ml == null || ml <= 0 || ml > 5000) {
                    Toast.makeText(this, R.string.water_button_invalid, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val label = labelInput.text.toString().trim()
                if (index != null && existing != null) buttons[index] = label to ml else buttons.add(label to ml)
                store.saveWaterButtons(buttons)
                refreshWaterButtons()
            }
            .setNegativeButton(android.R.string.cancel, null)
        if (index != null && existing != null) {
            builder.setNeutralButton(R.string.delete) { _, _ ->
                buttons.removeAt(index)
                store.saveWaterButtons(buttons)
                refreshWaterButtons()
            }
        }
        builder.show()
    }

    private fun refreshWater() {
        val ml = store.waterFor(date)
        val goal = store.waterGoal
        waterText.text = getString(
            R.string.water_line,
            fmt(round1(ml / 1000.0)),
            fmt(round1(goal / 1000.0))
        ) + if (ml >= goal && goal > 0) " ✓" else ""
    }

    private fun showWaterDialog() {
        val padding = (resources.displayMetrics.density * 20).toInt()
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            hint = getString(R.string.water_goal_hint)
            setText(store.waterGoal.toString())
        }
        val layout = android.widget.LinearLayout(this).apply {
            orientation = android.widget.LinearLayout.VERTICAL
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }
        store.currentWeight()?.let { weight ->
            val byWeight = (weight * 30).roundToInt()
            layout.addView(Chip(this).apply {
                text = getString(R.string.water_by_weight, byWeight, fmt(weight))
                setOnClickListener { input.setText(byWeight.toString()) }
            })
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.water_title)
            .setView(layout)
            .setPositiveButton(R.string.save) { _, _ ->
                input.text.toString().trim().toIntOrNull()?.takeIf { it > 0 }?.let {
                    store.waterGoal = it
                }
                refreshWater()
            }
            .setNeutralButton(R.string.water_reset) { _, _ ->
                store.setWater(date, 0)
                refreshWater()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun loadDate() {
        entries.clear()
        entries.addAll(store.entriesFor(date))
        adapter.rebuild()
        dateText.text = if (date == LocalDate.now()) {
            getString(R.string.today)
        } else {
            date.format(dateFormat)
        }
        nextDayButton.isEnabled = date.isBefore(LocalDate.now())
        nextDayButton.alpha = if (nextDayButton.isEnabled) 1f else 0.3f
        refreshSummary()
    }

    private fun addEntry(entry: Entry) {
        entries.add(entry)
        store.save(date, entries)
        adapter.rebuild()
        refreshSummary()
    }

    /** Боковое меню приложения. */
    private fun setUpDrawer() {
        navView.getHeaderView(0).findViewById<TextView>(R.id.navVersion).text =
            getString(R.string.version_label, currentVersion())
        navView.setNavigationItemSelectedListener { item ->
            drawerLayout.closeDrawers()
            when (item.itemId) {
                R.id.menu_stats -> startActivity(Intent(this, StatsActivity::class.java))
                R.id.menu_weight -> startActivity(Intent(this, WeightActivity::class.java))
                R.id.menu_products -> startActivity(Intent(this, ProductsActivity::class.java))
                R.id.menu_store_db -> StoreFoodsDialog.show(this)
                R.id.menu_dishes -> showDishesDialog()
                R.id.menu_reminder -> showReminderDialog()
                R.id.menu_export ->
                    exportLauncher.launch("calories-backup-${LocalDate.now()}.json")
                R.id.menu_csv -> csvLauncher.launch("calories-${LocalDate.now()}.csv")
                R.id.menu_import -> confirmImport()
                R.id.menu_updates -> checkForUpdateManually()
            }
            true
        }
    }

    // ---------- Блюда ----------

    /** Меню «Блюда»: создать новое или открыть существующее в редакторе. */
    private fun showDishesDialog() {
        val dishes = store.dishNames()
        val items = mutableListOf(getString(R.string.dish_create))
        dishes.mapTo(items) { name ->
            val product = store.dishProduct(name)
            val kcal = product?.let { (it.kcal100 * it.lastGrams / 100).roundToInt() } ?: 0
            getString(R.string.dish_item, name, kcal)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.dishes_title)
            .setItems(items.toTypedArray()) { _, which ->
                val name = if (which == 0) null else dishes[which - 1]
                startActivity(DishEditActivity.intent(this, name))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * Сохранить записи приёма пищи как блюдо. Вес каждой записи берётся из
     * подписи «(150 г)»; если его нет, запись считается порцией в 100 г.
     */
    private fun saveMealAsDish(meal: Int) {
        val mealEntries = entries.filter { it.meal == meal }
        if (mealEntries.isEmpty()) {
            Toast.makeText(this, R.string.meal_empty, Toast.LENGTH_SHORT).show()
            return
        }
        val gramsPattern = Regex("""\s*\((\d+(?:[.,]\d+)?) г\)$""")
        val components = mealEntries.map { entry ->
            entry.portion?.let { return@map it }
            val match = gramsPattern.find(entry.name)
            val grams = match?.groupValues?.get(1)?.let { parseNum(it) }?.takeIf { it > 0 } ?: 100.0
            val name = if (match != null) entry.name.removeRange(match.range) else entry.name
            Store.DishComponent(
                name = name,
                grams = grams,
                kcal100 = round1(entry.kcal * 100.0 / grams),
                protein100 = round1(entry.protein * 100.0 / grams),
                fat100 = round1(entry.fat * 100.0 / grams),
                carbs100 = round1(entry.carbs * 100.0 / grams)
            )
        }
        val input = EditText(this).apply {
            hint = getString(R.string.dish_name_hint)
            setText(resources.getStringArray(R.array.meals)[meal].substringAfter(' '))
            selectAll()
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.save_meal_as_dish)
            .setView(input)
            .setPositiveButton(R.string.save) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    Toast.makeText(this, R.string.name_required, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                if (name in store.dishNames()) {
                    Toast.makeText(this, R.string.dish_name_taken, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                store.saveDish(name, components)
                // Сразу открываем редактор — проверить состав и указать вес готового блюда
                startActivity(DishEditActivity.intent(this, name))
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    /**
     * По умолчанию DrawerLayout ловит свайп только у самой кромки экрана (~20dp).
     * Расширяем зону до 64dp, чтобы панель надёжно открывалась жестом.
     * Поля приватные, поэтому через рефлексию; при неудаче остаётся стандартная зона.
     */
    private fun widenDrawerSwipeZone() {
        try {
            val draggerField = DrawerLayout::class.java.getDeclaredField("mLeftDragger")
            draggerField.isAccessible = true
            val dragger = draggerField.get(drawerLayout) ?: return
            val edgeSizeField = dragger.javaClass.getDeclaredField("mEdgeSize")
            edgeSizeField.isAccessible = true
            val widened = (resources.displayMetrics.density * 64).toInt()
            edgeSizeField.setInt(dragger, maxOf(edgeSizeField.getInt(dragger), widened))
        } catch (e: Exception) {
            // Не критично
        }
    }

    /** Пункт «Напоминание» показывает текущее состояние. */
    private fun refreshReminderMenuItem() {
        val label = if (store.reminderEnabled) {
            getString(
                R.string.reminder_menu_on,
                String.format(Locale.US, "%02d:%02d", store.reminderHour, store.reminderMinute)
            )
        } else {
            getString(R.string.reminder_menu_off)
        }
        navView.menu.findItem(R.id.menu_reminder).title = "⏰ $label"
    }

    // ---------- Обновления ----------

    private fun currentVersion(): String =
        packageManager.getPackageInfo(packageName, 0).versionName ?: "0"

    /** Тихая проверка обновлений при запуске, не чаще раза в сутки. */
    private fun maybeCheckForUpdate() {
        val now = System.currentTimeMillis()
        if (now - store.updateCheckedAt < 24 * 60 * 60 * 1000L) return
        store.updateCheckedAt = now
        UpdateChecker.check { release ->
            if (isFinishing || release == null) return@check
            if (UpdateChecker.isNewer(release.version, currentVersion())) {
                showUpdateDialog(release)
            }
        }
    }

    private fun checkForUpdateManually() {
        Toast.makeText(this, R.string.update_checking, Toast.LENGTH_SHORT).show()
        UpdateChecker.check { release ->
            if (isFinishing) return@check
            when {
                release == null ->
                    Toast.makeText(this, R.string.update_error, Toast.LENGTH_SHORT).show()
                UpdateChecker.isNewer(release.version, currentVersion()) ->
                    showUpdateDialog(release)
                else ->
                    Toast.makeText(this, R.string.update_none, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showUpdateDialog(release: UpdateChecker.Release) {
        val message = release.notes.take(1500).ifEmpty {
            getString(R.string.update_available_message, currentVersion(), release.version)
        }
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.update_available_title, release.version))
            .setMessage(message)
            .setPositiveButton(R.string.update_download) { _, _ ->
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(release.downloadUrl)))
            }
            .setNegativeButton(R.string.update_later, null)
            .show()
    }

    // ---------- Напоминание ----------

    private fun showReminderDialog() {
        if (!store.reminderEnabled) {
            pickReminderTime()
            return
        }
        val options = arrayOf(
            getString(R.string.reminder_change),
            getString(R.string.reminder_disable)
        )
        AlertDialog.Builder(this)
            .setTitle(R.string.reminder_title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> pickReminderTime()
                    1 -> {
                        store.reminderEnabled = false
                        ReminderScheduler.cancel(this)
                        refreshReminderMenuItem()
                        Toast.makeText(this, R.string.reminder_disabled, Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun pickReminderTime() {
        requestNotificationPermissionIfNeeded()
        TimePickerDialog(
            this,
            { _, hour, minute ->
                store.reminderHour = hour
                store.reminderMinute = minute
                store.reminderEnabled = true
                ReminderScheduler.schedule(this)
                refreshReminderMenuItem()
                Toast.makeText(
                    this,
                    getString(
                        R.string.reminder_set,
                        String.format(Locale.US, "%02d:%02d", hour, minute)
                    ),
                    Toast.LENGTH_SHORT
                ).show()
            },
            store.reminderHour,
            store.reminderMinute,
            true
        ).show()
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    // ---------- Импорт/экспорт ----------

    private fun confirmImport() {
        AlertDialog.Builder(this)
            .setTitle(R.string.import_data)
            .setMessage(R.string.import_confirm)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                importLauncher.launch(
                    arrayOf("application/json", "text/plain", "application/octet-stream")
                )
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun showEditEntryDialog(position: Int) {
        if (position !in entries.indices) return
        val existing = entries[position]
        val portion = existing.portion
        if (portion == null) {
            showEntryDialog(position)
            return
        }
        val product = Product(portion.name, portion.kcal100, portion.protein100, portion.fat100,
            portion.carbs100, lastGrams = portion.grams)
        showPortionEditor(product, false, R.string.save, existing.meal) { grams, selectedMeal ->
            entries[position] = portion.copy(grams = grams).toEntry(existing.time, selectedMeal ?: existing.meal)
            store.save(date, entries)
            adapter.rebuild()
            refreshSummary()
        }
    }

    /**
     * Диалог записи: position == null — новая (ручной ввод),
     * иначе редактирование существующей (время сохраняется).
     */
    private fun showEntryDialog(position: Int?) {
        val existing = position?.let { entries[it] }
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_food, null)
        view.findViewById<TextView>(R.id.foodSubtitle).visibility = View.GONE

        val mealSpinner = view.findViewById<Spinner>(R.id.foodMeal)
        mealSpinner.visibility = View.VISIBLE
        mealSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_dropdown_item,
            resources.getStringArray(R.array.meals)
        )
        mealSpinner.setSelection(
            existing?.meal ?: mealForTime(LocalTime.now().format(timeFormat))
        )

        val nameInput = view.findViewById<EditText>(R.id.foodName)
        val kcalInput = view.findViewById<EditText>(R.id.foodKcal)
        val proteinInput = view.findViewById<EditText>(R.id.foodProtein)
        val fatInput = view.findViewById<EditText>(R.id.foodFat)
        val carbsInput = view.findViewById<EditText>(R.id.foodCarbs)

        if (existing != null) {
            nameInput.setText(existing.name)
            kcalInput.setText(existing.kcal.toString())
            proteinInput.setText(fmt(existing.protein))
            fatInput.setText(fmt(existing.fat))
            carbsInput.setText(fmt(existing.carbs))
        }

        AlertDialog.Builder(this)
            .setTitle(if (existing == null) R.string.detailed_add else R.string.edit_entry)
            .setView(view)
            .setPositiveButton(if (existing == null) R.string.add_word else R.string.save) { _, _ ->
                val kcal = parseNum(kcalInput.text.toString())
                if (kcal == null || kcal <= 0) {
                    Toast.makeText(this, R.string.enter_kcal, Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val entry = Entry(
                    name = nameInput.text.toString().trim()
                        .ifEmpty { getString(R.string.default_entry_name) },
                    kcal = kcal.roundToInt(),
                    time = existing?.time ?: LocalTime.now().format(timeFormat),
                    protein = parseNum(proteinInput.text.toString()) ?: 0.0,
                    fat = parseNum(fatInput.text.toString()) ?: 0.0,
                    carbs = parseNum(carbsInput.text.toString()) ?: 0.0,
                    meal = mealSpinner.selectedItemPosition
                )
                if (position == null) {
                    addEntry(entry)
                } else {
                    entries[position] = entry
                    store.save(date, entries)
                    adapter.rebuild()
                    refreshSummary()
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun confirmDelete(position: Int) {
        if (position !in entries.indices) return
        val entry = entries[position]
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_title)
            .setMessage(getString(R.string.delete_message, entry.name, entry.kcal))
            .setPositiveButton(R.string.delete) { _, _ ->
                entries.removeAt(position)
                store.save(date, entries)
                adapter.rebuild()
                refreshSummary()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    // ---------- Цели ----------

    // ---------- Сводка дня ----------

    /** «Белки 45 / 120»; полоска краснеет при превышении цели. */
    private fun updateMacroBar(
        bar: LinearProgressIndicator,
        label: TextView,
        labelRes: Int,
        value: Double,
        goalGrams: Int,
        colorRes: Int
    ) {
        val shown = fmt(round1(value))
        label.text = if (goalGrams > 0) {
            getString(R.string.macro_bar_goal, getString(labelRes), shown, goalGrams)
        } else {
            getString(R.string.macro_bar_plain, getString(labelRes), shown)
        }
        val over = goalGrams > 0 && value > goalGrams
        bar.setIndicatorColor(getColor(if (over) R.color.macro_over else colorRes))
        bar.max = if (goalGrams > 0) goalGrams else 1
        bar.setProgressCompat(if (goalGrams > 0) value.roundToInt().coerceAtMost(goalGrams) else 0, false)
    }

    private fun refreshSummary() {
        val total = entries.sumOf { it.kcal }
        val goals = store.goalsFor(date)
        val goal = goals.kcal

        eatenText.text = getString(R.string.eaten_total, total)
        goalText.text = getString(R.string.goal_value, goal)

        val remaining = goal - total
        remainingText.text = if (remaining >= 0) {
            getString(R.string.remaining, remaining)
        } else {
            getString(R.string.exceeded, -remaining)
        }

        updateMacroBar(proteinBar, proteinLabel, R.string.label_protein,
            entries.sumOf { it.protein }, goals.protein, R.color.macro_protein)
        updateMacroBar(fatBar, fatLabel, R.string.label_fat,
            entries.sumOf { it.fat }, goals.fat, R.color.macro_fat)
        updateMacroBar(carbsBar, carbsLabel, R.string.label_carbs,
            entries.sumOf { it.carbs }, goals.carbs, R.color.macro_carbs)

        refreshProteinPerKg()
        refreshWater()

        WidgetProvider.updateAll(this)
    }

    /** «Белок: 1,4 г/кг • цель 2 г/кг» — ключевая метрика на массе. */
    private fun refreshProteinPerKg() {
        val weight = store.currentWeight()
        if (weight == null || weight <= 0) {
            proteinPerKgText.visibility = View.GONE
            return
        }
        proteinPerKgText.visibility = View.VISIBLE
        val perKg = round1(entries.sumOf { it.protein } / weight)
        proteinPerKgText.text = getString(
            R.string.protein_per_kg_line,
            fmt(perKg),
            fmt(round1(store.proteinPerKg))
        )
    }
}
