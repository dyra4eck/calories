package com.dyra.calories

import android.content.Context

/**
 * Единый поиск продуктов: мои продукты → встроенная база → магазинные товары
 * (если база скачана). Вызывать не на главном потоке — читает SQLite.
 */
class FoodSearch(context: Context) {

    enum class Source { MINE, BASIC, STORE, DISH }

    data class Hit(val product: Product, val source: Source, val score: Int)

    private val appContext = context.applicationContext

    fun search(text: String, limit: Int = 40): List<Hit> {
        val query = FoodText.Query(text)
        if (query.isEmpty) return emptyList()

        val hits = mutableListOf<Hit>()
        val store = Store(appContext)
        for (name in store.dishNames()) {
            val score = query.score(FoodText.Indexed(name))
            if (score > 0) store.dishProduct(name)?.let { hits.add(Hit(it, Source.DISH, score + 100)) }
        }
        val mine = store.products()
        val mineNames = mine.map { FoodText.normalize(it.name) }.toHashSet()
        val mineBarcodes = mine.mapNotNull { it.barcode }.toHashSet()

        for (product in mine) {
            val score = query.score(FoodText.Indexed(product.name))
            // Свои и часто используемые продукты — выше
            if (score > 0) hits.add(Hit(product, Source.MINE, score + 40 + minOf(product.uses, 20) * 2))
        }
        for (item in BasicFoods.all(appContext)) {
            if (FoodText.normalize(item.product.name) in mineNames) continue
            val score = query.score(item.index)
            if (score > 0) hits.add(Hit(item.product, Source.BASIC, score + 10))
        }
        for (product in StoreFoods.search(appContext, query.sqlFragments)) {
            if (product.barcode?.let { it in mineBarcodes } == true) continue
            if (FoodText.normalize(product.name) in mineNames) continue
            val score = query.score(FoodText.Indexed(product.name))
            if (score > 0) hits.add(Hit(product, Source.STORE, score))
        }
        return hits.sortedByDescending { it.score }.take(limit)
    }
}
