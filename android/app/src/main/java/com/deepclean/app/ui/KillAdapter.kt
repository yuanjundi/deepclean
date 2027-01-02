package com.deepclean.app.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.deepclean.app.R
import com.deepclean.app.databinding.ItemKillAppBinding
import com.deepclean.app.engine.KillEngine
import com.deepclean.app.util.formatBytes

class KillAdapter(
    private val ctx: Context,
    private val items: List<KillEngine.BgApp>,
    private val selected: HashSet<String>,
    private val onToggle: () -> Unit
) : RecyclerView.Adapter<KillAdapter.VH>() {

    class VH(val b: ItemKillAppBinding) : RecyclerView.ViewHolder(b.root)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val b = ItemKillAppBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        return VH(b)
    }

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val it = items[position]
        val b = holder.b
        b.tvLabel.text = it.label
        val memTxt = if (it.memKb > 0) "占用约 ${formatBytes(it.memKb * 1024L)}" else "占用内存统计不可用"
        val procTxt = if (it.procCount > 1) " · ${it.procCount} 个进程" else ""
        b.tvMem.text = "$memTxt$procTxt · ${it.pkg}"
        try {
            b.ivIcon.setImageDrawable(ctx.packageManager.getApplicationIcon(it.pkg))
        } catch (_: Throwable) {
            b.ivIcon.setImageResource(R.drawable.ic_apps)
            b.ivIcon.setColorFilter(0xFF0B9E7F.toInt())
        }
        // 先解绑再设置，避免复用触发误回调
        b.cbSelect.setOnCheckedChangeListener(null)
        b.cbSelect.isChecked = selected.contains(it.pkg)
        b.cbSelect.setOnCheckedChangeListener { _, checked ->
            if (checked) selected.add(it.pkg) else selected.remove(it.pkg)
            onToggle()
        }
        b.root.setOnClickListener { b.cbSelect.toggle() }
    }
}
