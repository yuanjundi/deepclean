package com.deepclean.app.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.deepclean.app.R
import com.deepclean.app.databinding.ItemPlanAppBinding
import com.deepclean.app.engine.PlanUsage
import com.deepclean.app.util.formatBytes

class PlanAdapter(
    private val ctx: Context,
    private val items: List<PlanUsage>,
    private val selected: HashSet<String>,
    private val onToggle: () -> Unit
) : RecyclerView.Adapter<PlanAdapter.VH>() {

    class VH(val b: ItemPlanAppBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemPlanAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val it = items[position]
        val plan = it.plan
        val b = holder.b
        b.tvName.text = plan.name
        b.tvCategory.text = plan.category
        b.tvSize.text = formatBytes(it.bytes)
        b.tvFeatures.text = plan.features
        b.tvSafe.text = plan.safeNote
        try {
            b.ivIcon.setImageDrawable(ctx.packageManager.getApplicationIcon(plan.pkg))
        } catch (_: Throwable) {
            b.ivIcon.setImageResource(R.drawable.ic_apps)
            b.ivIcon.setColorFilter(0xFF0B9E7F.toInt())
        }
        b.cbSelect.setOnCheckedChangeListener(null)
        b.cbSelect.isChecked = selected.contains(plan.pkg)
        b.cbSelect.setOnCheckedChangeListener { _, checked ->
            if (checked) selected.add(plan.pkg) else selected.remove(plan.pkg)
            onToggle()
        }
        b.root.setOnClickListener { b.cbSelect.toggle() }
    }
}
