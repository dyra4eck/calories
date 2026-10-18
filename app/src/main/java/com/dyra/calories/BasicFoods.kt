package com.dyra.calories

import android.content.Context

/** Встроенная база обычных продуктов (assets/foods/*.tsv), загружается один раз. */
object BasicFoods {

    class Item(val product: Product, val index: FoodText.Indexed)

    @Volatile
    private var items: List<Item>? = null

    fun all(context: Context): List<Item> {
        items?.let { return it }
        synchronized(this) {
            items?.let { return it }
            val loaded = load(context.applicationContext)
            items = loaded
            return loaded
        }
    }

    private fun load(context: Context): List<Item> {
        val assets = context.assets
        val files = assets.list("foods")?.filter { it.endsWith(".tsv") }?.sorted() ?: return emptyList()
        val result = mutableListOf<Item>()
        for (file in files) {
            assets.open("foods/$file").bufferedReader().useLines { lines ->
                for (raw in lines) {
                    val line = raw.trim()
                    if (line.isEmpty() || line.startsWith("#")) continue
                    val parts = line.split(';')
                    if (parts.size < 5) continue
                    val product = Product(
                        name = parts[0].trim(),
                        kcal100 = parts[1].toDoubleOrNull() ?: continue,
                        protein100 = parts[2].toDoubleOrNull() ?: 0.0,
                        fat100 = parts[3].toDoubleOrNull() ?: 0.0,
                        carbs100 = parts[4].toDoubleOrNull() ?: 0.0
                    )
                    val keywords = parts.getOrElse(5) { "" }
                    result.add(Item(product, FoodText.Indexed(product.name, keywords)))
                }
            }
        }
        return result
    }
}
