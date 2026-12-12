package com.dyra.calories

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Хранилище на SharedPreferences: записи и продукты лежат в виде JSON. */
class Store(context: Context) {

    private val prefs = context.getSharedPreferences("calories", Context.MODE_PRIVATE)

    var goal: Int
        get() = prefs.getInt("goal", 2000)
        set(value) = prefs.edit().putInt("goal", value).apply()

    /** Цели по БЖУ в граммах; 0 — цель не задана. */
    var goalProtein: Int
        get() = prefs.getInt("goal_protein", 0)
        set(value) = prefs.edit().putInt("goal_protein", value).apply()

    var goalFat: Int
        get() = prefs.getInt("goal_fat", 0)
        set(value) = prefs.edit().putInt("goal_fat", value).apply()

    /** Режим экрана целей: 0 — граммы, 1 — проценты, 2 — г на кг веса. */
    var goalMode: Int
        get() = prefs.getInt("goal_mode", 1)
        set(value) = prefs.edit().putInt("goal_mode", value).apply()

    /** Доли БЖУ в процентах от калорий для режима «проценты». */
    var goalPercents: Triple<Int, Int, Int>
        get() = Triple(
            prefs.getInt("goal_pct_p", 30),
            prefs.getInt("goal_pct_f", 30),
            prefs.getInt("goal_pct_c", 40)
        )
        set(value) = prefs.edit()
            .putInt("goal_pct_p", value.first)
            .putInt("goal_pct_f", value.second)
            .putInt("goal_pct_c", value.third)
            .apply()

    /** Белки и жиры в г/кг веса для режима «г на кг». */
    var goalPerKg: Pair<Double, Double>
        get() = prefs.getFloat("goal_pkg_p", 2.0f).toDouble() to prefs.getFloat("goal_pkg_f", 1.0f).toDouble()
        set(value) = prefs.edit()
            .putFloat("goal_pkg_p", value.first.toFloat())
            .putFloat("goal_pkg_f", value.second.toFloat())
            .apply()

    var goalCarbs: Int
        get() = prefs.getInt("goal_carbs", 0)
        set(value) = prefs.edit().putInt("goal_carbs", value).apply()

    data class Goals(val kcal: Int, val protein: Int, val fat: Int, val carbs: Int)

    /** Цели на день (пока одинаковые для всех дней). */
    @Suppress("UNUSED_PARAMETER")
    fun goalsFor(date: LocalDate): Goals = Goals(goal, goalProtein, goalFat, goalCarbs)

    var reminderEnabled: Boolean
        get() = prefs.getBoolean("reminder_on", false)
        set(value) = prefs.edit().putBoolean("reminder_on", value).apply()

    var reminderHour: Int
        get() = prefs.getInt("reminder_hour", 20)
        set(value) = prefs.edit().putInt("reminder_hour", value).apply()

    var reminderMinute: Int
        get() = prefs.getInt("reminder_minute", 0)
        set(value) = prefs.edit().putInt("reminder_minute", value).apply()

    /** Когда в последний раз тихо проверяли обновления (мс с эпохи). */
    var updateCheckedAt: Long
        get() = prefs.getLong("update_checked_at", 0L)
        set(value) = prefs.edit().putLong("update_checked_at", value).apply()

    // ---------- Вес и параметры тела ----------

    /** Целевой вес в кг; 0 — не задан. */
    var targetWeight: Double
        get() = prefs.getFloat("target_weight", 0f).toDouble()
        set(value) = prefs.edit().putFloat("target_weight", value.toFloat()).apply()

    var profileMale: Boolean
        get() = prefs.getBoolean("profile_male", true)
        set(value) = prefs.edit().putBoolean("profile_male", value).apply()

    /** Возраст в годах; 0 — профиль не заполнен. */
    var profileAge: Int
        get() = prefs.getInt("profile_age", 0)
        set(value) = prefs.edit().putInt("profile_age", value).apply()

    /** Рост в см; 0 — профиль не заполнен. */
    var profileHeight: Int
        get() = prefs.getInt("profile_height", 0)
        set(value) = prefs.edit().putInt("profile_height", value).apply()

    /** Индекс уровня активности (см. MacroCalculator.ACTIVITY_FACTORS). */
    var profileActivity: Int
        get() = prefs.getInt("profile_activity", 2)
        set(value) = prefs.edit().putInt("profile_activity", value).apply()

    /** Записи веса по датам, отсортированы от старых к новым. */
    fun weights(): List<Pair<LocalDate, Double>> {
        val raw = prefs.getString("weights", null) ?: return emptyList()
        val obj = JSONObject(raw)
        val list = mutableListOf<Pair<LocalDate, Double>>()
        for (key in obj.keys()) {
            try {
                list.add(LocalDate.parse(key) to obj.getDouble(key))
            } catch (e: Exception) {
                // Битую запись пропускаем
            }
        }
        return list.sortedBy { it.first }
    }

    /** Последняя запись веса — текущий вес; null, если записей нет. */
    fun currentWeight(): Double? = weights().lastOrNull()?.second

    fun setWeight(date: LocalDate, kg: Double) {
        val obj = JSONObject(prefs.getString("weights", null) ?: "{}")
        obj.put(date.toString(), kg)
        prefs.edit().putString("weights", obj.toString()).apply()
    }

    fun removeWeight(date: LocalDate) {
        val obj = JSONObject(prefs.getString("weights", null) ?: "{}")
        obj.remove(date.toString())
        prefs.edit().putString("weights", obj.toString()).apply()
    }

    private fun entriesFromJson(array: JSONArray): MutableList<Entry> {
        val list = mutableListOf<Entry>()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val time = obj.optString("time")
            list.add(
                Entry(
                    name = obj.optString("name"),
                    kcal = obj.optInt("kcal"),
                    time = time,
                    protein = obj.optDouble("protein", 0.0),
                    fat = obj.optDouble("fat", 0.0),
                    carbs = obj.optDouble("carbs", 0.0),
                    // У старых записей приёма пищи нет — определяем по времени
                    meal = if (obj.has("meal")) obj.getInt("meal") else mealForTime(time),
                    portion = obj.optJSONObject("portion")?.let(::readComponent)
                )
            )
        }
        return list
    }

    private fun entriesToJson(entries: List<Entry>): JSONArray {
        val array = JSONArray()
        for (entry in entries) {
            array.put(
                JSONObject()
                    .put("name", entry.name)
                    .put("kcal", entry.kcal)
                    .put("time", entry.time)
                    .put("protein", entry.protein)
                    .put("fat", entry.fat)
                    .put("carbs", entry.carbs)
                    .put("meal", entry.meal)
                    .put("portion", entry.portion?.let(::componentJson))
            )
        }
        return array
    }

    fun entriesFor(date: LocalDate): MutableList<Entry> {
        val raw = prefs.getString(key(date), null) ?: return mutableListOf()
        return entriesFromJson(JSONArray(raw))
    }

    fun save(date: LocalDate, entries: List<Entry>) {
        if (entries.isEmpty()) {
            prefs.edit().remove(key(date)).apply()
            return
        }
        prefs.edit().putString(key(date), entriesToJson(entries).toString()).apply()
    }

    // ---------- Вода ----------

    /** Дневная норма воды в мл. */
    var waterGoal: Int
        get() = prefs.getInt("water_goal", 2000)
        set(value) = prefs.edit().putInt("water_goal", value).apply()

    fun waterFor(date: LocalDate): Int = prefs.getInt("water_$date", 0)

    fun setWater(date: LocalDate, ml: Int) {
        if (ml <= 0) {
            prefs.edit().remove("water_$date").apply()
        } else {
            prefs.edit().putInt("water_$date", ml).apply()
        }
    }

    /** Кнопки быстрого добавления воды: подпись и объём в мл. */
    fun waterButtons(): List<Pair<String, Int>> {
        val raw = prefs.getString("water_buttons", null)
            ?: return listOf("Стакан" to 250)
        val array = JSONArray(raw)
        return (0 until array.length()).map { i ->
            val obj = array.getJSONObject(i)
            obj.optString("l") to obj.optInt("ml")
        }.filter { it.second > 0 }
    }

    fun saveWaterButtons(buttons: List<Pair<String, Int>>) {
        val array = JSONArray()
        for ((label, ml) in buttons) array.put(JSONObject().put("l", label).put("ml", ml))
        prefs.edit().putString("water_buttons", array.toString()).apply()
    }

    /** Норма белка в г/кг веса — для индикатора и калькулятора КБЖУ. */
    var proteinPerKg: Double
        get() = prefs.getFloat("protein_per_kg", 1.8f).toDouble()
        set(value) = prefs.edit().putFloat("protein_per_kg", value.toFloat()).apply()

    // ---------- Блюда (наборы продуктов с граммовками) ----------

    /** Компонент блюда: продукт и его вес; КБЖУ на 100 г зафиксированы при создании. */
    data class DishComponent(
        val name: String,
        val grams: Double,
        val kcal100: Double,
        val protein100: Double,
        val fat100: Double,
        val carbs100: Double
    )

    fun dishNames(): List<String> {
        val obj = JSONObject(prefs.getString("dishes", null) ?: return emptyList())
        return obj.keys().asSequence().toList().sorted()
    }

    /** Состав блюда: старый формат — массив, новый — {"items": [...], "cooked": г}. */
    private fun dishItems(obj: JSONObject, name: String): JSONArray? =
        obj.optJSONArray(name) ?: obj.optJSONObject(name)?.optJSONArray("items")

    /** Вес готового блюда в граммах; 0 — не задан (берётся сумма компонентов). */
    fun dishCookedGrams(name: String): Double {
        val obj = JSONObject(prefs.getString("dishes", null) ?: return 0.0)
        return obj.optJSONObject(name)?.optDouble("cooked", 0.0) ?: 0.0
    }

    private fun readComponent(item: JSONObject) = DishComponent(
        name = item.optString("n"),
        grams = item.optDouble("g", 0.0),
        kcal100 = item.optDouble("k", 0.0),
        protein100 = item.optDouble("p", 0.0),
        fat100 = item.optDouble("f", 0.0),
        carbs100 = item.optDouble("c", 0.0)
    )

    private fun componentJson(component: DishComponent) =
        JSONObject()
            .put("n", component.name)
            .put("g", component.grams)
            .put("k", component.kcal100)
            .put("p", component.protein100)
            .put("f", component.fat100)
            .put("c", component.carbs100)

    fun dishComponents(name: String): List<DishComponent> {
        val obj = JSONObject(prefs.getString("dishes", null) ?: return emptyList())
        val array = dishItems(obj, name) ?: return emptyList()
        val list = mutableListOf<DishComponent>()
        for (i in 0 until array.length()) {
            val item = array.getJSONObject(i)
            list.add(readComponent(item))
        }
        return list
    }

    fun saveDish(name: String, components: List<DishComponent>, cookedGrams: Double = 0.0) {
        val obj = JSONObject(prefs.getString("dishes", null) ?: "{}")
        val array = JSONArray()
        for (component in components) {
            array.put(componentJson(component))
        }
        obj.put(name, JSONObject().put("items", array).put("cooked", cookedGrams))
        prefs.edit().putString("dishes", obj.toString()).apply()
    }

    fun deleteDish(name: String) {
        val obj = JSONObject(prefs.getString("dishes", null) ?: return)
        obj.remove(name)
        prefs.edit().putString("dishes", obj.toString()).apply()
    }

    fun products(): MutableList<Product> {
        val raw = prefs.getString("products", null) ?: return mutableListOf()
        val array = JSONArray(raw)
        val list = mutableListOf<Product>()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            list.add(
                Product(
                    name = obj.optString("name"),
                    kcal100 = obj.optDouble("kcal", 0.0),
                    protein100 = obj.optDouble("protein", 0.0),
                    fat100 = obj.optDouble("fat", 0.0),
                    carbs100 = obj.optDouble("carbs", 0.0),
                    barcode = obj.optString("barcode").ifEmpty { null },
                    uses = obj.optInt("uses", 0),
                    lastGrams = obj.optDouble("last_g", 0.0)
                )
            )
        }
        return list
    }

    fun saveProducts(products: List<Product>) {
        val array = JSONArray()
        for (product in products) {
            val obj = JSONObject()
                .put("name", product.name)
                .put("kcal", product.kcal100)
                .put("protein", product.protein100)
                .put("fat", product.fat100)
                .put("carbs", product.carbs100)
                .put("uses", product.uses)
            if (product.lastGrams > 0) obj.put("last_g", product.lastGrams)
            product.barcode?.let { obj.put("barcode", it) }
            array.put(obj)
        }
        prefs.edit().putString("products", array.toString()).apply()
    }

    /**
     * Отметить использование продукта (для сортировки по частоте). Продукт из
     * встроенной или магазинной базы при первом использовании копируется в свою.
     */
    fun rememberProduct(product: Product, grams: Double) {
        val list = products()
        val key = FoodText.normalize(product.name)
        val index = list.indexOfFirst {
            (product.barcode != null && it.barcode == product.barcode) ||
                FoodText.normalize(it.name) == key
        }
        if (index >= 0) {
            list[index] = list[index].copy(uses = list[index].uses + 1, lastGrams = grams)
        } else {
            list.add(product.copy(uses = 1, lastGrams = grams))
        }
        saveProducts(list)
    }

    /**
     * Блюдо как продукт: КБЖУ на 100 г готового блюда (по весу после
     * готовки, если задан, иначе по сумме компонентов); lastGrams — вес
     * всего блюда (порция по умолчанию).
     */
    fun dishProduct(name: String): Product? {
        val components = dishComponents(name)
        val cooked = dishCookedGrams(name)
        val grams = if (cooked > 0) cooked else components.sumOf { it.grams }
        if (grams <= 0 || components.isEmpty()) return null
        fun per100(value: (DishComponent) -> Double) =
            round1(components.sumOf { value(it) * it.grams / 100.0 } * 100.0 / grams)
        return Product(
            name = name,
            kcal100 = per100 { it.kcal100 },
            protein100 = per100 { it.protein100 },
            fat100 = per100 { it.fat100 },
            carbs100 = per100 { it.carbs100 },
            lastGrams = round1(grams)
        )
    }

    /** Полный дамп данных (цели, продукты, записи по дням) в JSON. */
    fun exportJson(): String {
        val days = JSONObject()
        val water = JSONObject()
        for ((key, value) in prefs.all) {
            if (key.startsWith("entries_") && value is String) {
                days.put(key.removePrefix("entries_"), JSONArray(value))
            }
            if (key.startsWith("water_") && key != "water_goal" && value is Int) {
                water.put(key.removePrefix("water_"), value)
            }
        }
        return JSONObject()
            .put("waterGoal", waterGoal)
            .put("waterButtons", JSONArray(prefs.getString("water_buttons", "[]")))
            .put("proteinPerKg", proteinPerKg)
            .put("water", water)
            .put("dishes", JSONObject(prefs.getString("dishes", "{}")))
            .put("goal", goal)
            .put("goalProtein", goalProtein)
            .put("goalFat", goalFat)
            .put("goalCarbs", goalCarbs)
            .put("targetWeight", targetWeight)
            .put(
                "profile",
                JSONObject()
                    .put("male", profileMale)
                    .put("age", profileAge)
                    .put("height", profileHeight)
                    .put("activity", profileActivity)
            )
            .put("weights", JSONObject(prefs.getString("weights", "{}")))
            .put("products", JSONArray(prefs.getString("products", "[]")))
            .put("days", days)
            .toString(2)
    }

    /** Восстановление из дампа: полностью заменяет текущие данные. */
    fun importJson(text: String) {
        val root = JSONObject(text)
        val goalValue = root.optInt("goal", 2000)
        val productsValue = root.optJSONArray("products")
        val daysValue = root.optJSONObject("days")

        val reminderOn = reminderEnabled
        val reminderH = reminderHour
        val reminderM = reminderMinute

        val editor = prefs.edit().clear()
        editor.putInt("goal", goalValue)
        editor.putInt("goal_protein", root.optInt("goalProtein", 0))
        editor.putInt("goal_fat", root.optInt("goalFat", 0))
        editor.putInt("goal_carbs", root.optInt("goalCarbs", 0))
        editor.putBoolean("reminder_on", reminderOn)
        editor.putInt("reminder_hour", reminderH)
        editor.putInt("reminder_minute", reminderM)
        editor.putFloat("target_weight", root.optDouble("targetWeight", 0.0).toFloat())
        root.optJSONObject("profile")?.let { profile ->
            editor.putBoolean("profile_male", profile.optBoolean("male", true))
            editor.putInt("profile_age", profile.optInt("age", 0))
            editor.putInt("profile_height", profile.optInt("height", 0))
            editor.putInt("profile_activity", profile.optInt("activity", 2))
        }
        root.optJSONObject("weights")?.let { editor.putString("weights", it.toString()) }
        editor.putInt("water_goal", root.optInt("waterGoal", 2000))
        root.optJSONArray("waterButtons")?.takeIf { it.length() > 0 }?.let {
            editor.putString("water_buttons", it.toString())
        }
        editor.putFloat("protein_per_kg", root.optDouble("proteinPerKg", 1.8).toFloat())
        root.optJSONObject("water")?.let { water ->
            for (key in water.keys()) {
                editor.putInt("water_$key", water.getInt(key))
            }
        }
        root.optJSONObject("dishes")?.let { editor.putString("dishes", it.toString()) }
        productsValue?.let { editor.putString("products", it.toString()) }
        daysValue?.let { days ->
            for (key in days.keys()) {
                editor.putString("entries_$key", days.getJSONArray(key).toString())
            }
        }
        editor.apply()
    }

    /**
     * Дневник в CSV (разделитель «;», как ждёт русский Excel):
     * дата, КБЖУ за день, вода, вес.
     */
    fun exportCsv(): String {
        val dates = sortedSetOf<LocalDate>()
        for (key in prefs.all.keys) {
            val dateString = when {
                key.startsWith("entries_") -> key.removePrefix("entries_")
                key.startsWith("water_") && key != "water_goal" -> key.removePrefix("water_")
                else -> null
            }
            dateString?.let {
                try {
                    dates.add(LocalDate.parse(it))
                } catch (e: Exception) {
                    // Не дата — пропускаем
                }
            }
        }
        dates.addAll(weights().map { it.first })

        val weightByDate = weights().toMap()
        val sb = StringBuilder("Дата;Ккал;Белки;Жиры;Углеводы;Вода (мл);Вес (кг)\n")
        for (date in dates) {
            val entries = entriesFor(date)
            sb.append(date).append(';')
                .append(entries.sumOf { it.kcal }).append(';')
                .append(fmt(round1(entries.sumOf { it.protein }))).append(';')
                .append(fmt(round1(entries.sumOf { it.fat }))).append(';')
                .append(fmt(round1(entries.sumOf { it.carbs }))).append(';')
                .append(waterFor(date)).append(';')
                .append(weightByDate[date]?.let { fmt(it) } ?: "").append('\n')
        }
        return sb.toString()
    }

    private fun key(date: LocalDate) = "entries_$date"
}
