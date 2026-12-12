package com.dyra.calories

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Строки экрана добавления еды: продукты, блюда и служебные действия. */
class AddFoodAdapter(
    private val onClick: (Row) -> Unit,
    private val onLongClick: (Row) -> Boolean,
    private val allowQuickAdd: Boolean,
    private val onQuickAdd: (Product) -> Unit
) : RecyclerView.Adapter<AddFoodAdapter.Holder>() {

    sealed class Row {
        class Food(val product: Product, val source: FoodSearch.Source) : Row()
        class Dish(val product: Product) : Row()
        class RepeatMeal(val meal: Int, val count: Int) : Row()
        class Online(val query: String) : Row()
        object DownloadStore : Row()
        object CreateDish : Row()
    }

    class Holder(view: View) : RecyclerView.ViewHolder(view) {
        val quick: TextView = view.findViewById(R.id.quickAdd)
        val title: TextView = view.findViewById(R.id.hitName)
        val details: TextView = view.findViewById(R.id.hitDetails)
    }

    private var rows: List<Row> = emptyList()

    fun submit(newRows: List<Row>) {
        rows = newRows
        notifyDataSetChanged()
    }

    override fun getItemCount() = rows.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_food_hit, parent, false)
        return Holder(view)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val context = holder.itemView.context
        val row = rows[position]
        val recent = (row as? Row.Food)?.product?.takeIf { allowQuickAdd && it.lastGrams > 0 }
        holder.quick.visibility = if (recent == null) View.GONE else View.VISIBLE
        if (recent != null) {
            holder.quick.text = context.getString(R.string.quick_grams, fmt(recent.lastGrams))
            holder.quick.contentDescription = context.getString(R.string.quick_add_desc, recent.name, fmt(recent.lastGrams))
            holder.quick.setOnClickListener { onQuickAdd(recent) }
        }
        when (row) {
            is Row.Food -> {
                holder.title.text = row.product.name
                holder.details.visibility = View.VISIBLE
                holder.details.text = context.getString(
                    R.string.hit_details,
                    fmt(row.product.kcal100),
                    fmt(row.product.protein100),
                    fmt(row.product.fat100),
                    fmt(row.product.carbs100),
                    context.getString(
                        when (row.source) {
                            FoodSearch.Source.MINE -> R.string.source_mine
                            FoodSearch.Source.BASIC -> R.string.source_basic
                            FoodSearch.Source.DISH -> R.string.my_dish
                            FoodSearch.Source.STORE -> R.string.source_store
                        }
                    )
                )
            }
            is Row.Dish -> {
                holder.title.text = context.getString(R.string.dish_row_title, row.product.name)
                holder.details.visibility = View.VISIBLE
                holder.details.text = context.getString(
                    R.string.dish_row_details,
                    ((row.product.kcal100 * row.product.lastGrams) / 100).toInt(),
                    fmt(row.product.lastGrams),
                    fmt(row.product.kcal100)
                )
            }
            is Row.RepeatMeal -> {
                val mealName = context.resources.getStringArray(R.array.meals)[row.meal].substringAfter(' ').lowercase()
                holder.title.text = context.getString(R.string.repeat_meal, mealName, row.count)
                holder.details.visibility = View.GONE
            }
            is Row.Online -> {
                holder.title.text = context.getString(R.string.search_online_row, row.query)
                holder.details.visibility = View.GONE
            }
            Row.DownloadStore -> {
                holder.title.text = context.getString(R.string.search_download_row)
                holder.details.visibility = View.GONE
            }
            Row.CreateDish -> {
                holder.title.text = context.getString(R.string.dish_create)
                holder.details.visibility = View.VISIBLE
                holder.details.text = context.getString(R.string.dish_create_details)
            }
        }
        holder.itemView.setOnClickListener { onClick(row) }
        holder.itemView.setOnLongClickListener { onLongClick(row) }
    }
}
