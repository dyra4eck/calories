package com.dyra.calories

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Filter
import android.widget.Filterable
import android.widget.TextView

/** Подсказки поля поиска: найденные продукты и служебные строки в конце списка. */
class FoodSearchAdapter(context: Context) : BaseAdapter(), Filterable {

    sealed class Row {
        data class Food(val hit: FoodSearch.Hit) : Row()
        data class Online(val query: String) : Row()
        object DownloadStore : Row()
    }

    private val appContext = context.applicationContext
    private val inflater = LayoutInflater.from(context)
    private val search = FoodSearch(appContext)
    private var rows: List<Row> = emptyList()

    override fun getCount() = rows.size

    override fun getItem(position: Int): Row = rows[position]

    override fun getItemId(position: Int) = position.toLong()

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val view = convertView ?: inflater.inflate(R.layout.item_food_hit, parent, false)
        val title = view.findViewById<TextView>(R.id.hitName)
        val details = view.findViewById<TextView>(R.id.hitDetails)
        when (val row = rows[position]) {
            is Row.Food -> {
                val product = row.hit.product
                title.text = product.name
                val source = appContext.getString(
                    when (row.hit.source) {
                        FoodSearch.Source.MINE -> R.string.source_mine
                        FoodSearch.Source.BASIC -> R.string.source_basic
                        FoodSearch.Source.STORE -> R.string.source_store
                    }
                )
                details.text = appContext.getString(
                    R.string.hit_details,
                    fmt(product.kcal100),
                    fmt(product.protein100),
                    fmt(product.fat100),
                    fmt(product.carbs100),
                    source
                )
                details.visibility = View.VISIBLE
            }
            is Row.Online -> {
                title.text = appContext.getString(R.string.search_online_row, row.query)
                details.visibility = View.GONE
            }
            Row.DownloadStore -> {
                title.text = appContext.getString(R.string.search_download_row)
                details.visibility = View.GONE
            }
        }
        return view
    }

    override fun getFilter(): Filter = object : Filter() {
        // Выполняется в фоновом потоке AutoCompleteTextView
        override fun performFiltering(constraint: CharSequence?): FilterResults {
            val text = constraint?.toString()?.trim().orEmpty()
            val result = mutableListOf<Row>()
            if (text.isNotEmpty()) {
                search.search(text).mapTo(result) { Row.Food(it) }
                result.add(Row.Online(text))
                if (!StoreFoods.isInstalled(appContext)) result.add(Row.DownloadStore)
            }
            return FilterResults().apply {
                values = result
                count = result.size
            }
        }

        @Suppress("UNCHECKED_CAST")
        override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
            rows = (results?.values as? List<Row>).orEmpty()
            if (rows.isEmpty()) notifyDataSetInvalidated() else notifyDataSetChanged()
        }

        // Поле очищается после выбора, поэтому подставлять в него нечего
        override fun convertResultToString(resultValue: Any?): CharSequence = ""
    }
}
