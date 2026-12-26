package com.custom.simautodns

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Filter
import android.widget.LinearLayout
import android.widget.TextView

/** One row in the DoT hostname dropdown: a preset or a saved custom hostname. */
data class DnsChoice(val label: String, val host: String, val isHistory: Boolean)

/**
 * Dropdown rows for the DoT hostname field. Presets show "Name 1.1.1.1" over the
 * hostname; history rows show the hostname with a ✕ to delete that entry.
 */
class DnsChoiceAdapter(
    context: Context,
    private val onDeleteHistory: (String) -> Unit
) : ArrayAdapter<DnsChoice>(context, 0) {

    private var all: List<DnsChoice> = emptyList()
    private var shown: List<DnsChoice> = emptyList()

    fun setChoices(choices: List<DnsChoice>) {
        all = choices
        shown = choices
        notifyDataSetChanged()
    }

    override fun getCount(): Int = shown.size
    override fun getItem(position: Int): DnsChoice = shown[position]

    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val choice = shown[position]
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(8), dp(10))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        texts.addView(TextView(context).apply {
            text = choice.label
            textSize = 16f
        })
        if (choice.label != choice.host) {
            texts.addView(TextView(context).apply {
                text = choice.host
                textSize = 13f
                alpha = 0.65f
            })
        }
        row.addView(texts)
        if (choice.isHistory) {
            row.addView(TextView(context).apply {
                text = "✕"
                textSize = 16f
                alpha = 0.65f
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setOnClickListener { onDeleteHistory(choice.host) }
            })
        }
        return row
    }

    override fun getFilter(): Filter = object : Filter() {
        override fun performFiltering(constraint: CharSequence?): FilterResults {
            // Always offer the full list; the field holds a hostname, not a search query.
            return FilterResults().apply {
                values = all
                count = all.size
            }
        }

        @Suppress("UNCHECKED_CAST")
        override fun publishResults(constraint: CharSequence?, results: FilterResults?) {
            shown = (results?.values as? List<DnsChoice>) ?: all
            if (shown.isEmpty()) notifyDataSetInvalidated() else notifyDataSetChanged()
        }

        override fun convertResultToString(resultValue: Any?): CharSequence =
            (resultValue as? DnsChoice)?.host ?: ""
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
