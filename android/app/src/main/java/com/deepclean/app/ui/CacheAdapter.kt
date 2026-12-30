package com.deepclean.app.ui

import android.content.Context
import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.deepclean.app.databinding.ItemAppCacheBinding
import com.deepclean.app.model.AppCacheInfo
import com.deepclean.app.util.formatBytes
import com.google.android.material.card.MaterialCardView

class CacheAdapter(
    private val ctx: Context,
    private val items: List<AppCacheInfo>,
    private val selectable: Boolean,
    private val selected: MutableSet<String>,
    private val onChange: () -> Unit
) : RecyclerView.Adapter<CacheAdapter.VH>() {

    class VH(val b: ItemAppCacheBinding) : RecyclerView.ViewHolder(b.root)

    private val iconCache = LruCache<String, Drawable>(160)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH =
        VH(ItemAppCacheBinding.inflate(LayoutInflater.from(parent.context), parent, false))

    override fun getItemCount(): Int = items.size

    override fun onBindViewHolder(holder: VH, position: Int) {
        val info = items[position]
        val b = holder.b
        b.tvLabel.text = info.label
        b.tvPkg.text = if (info.isSystem) "${info.pkg} · 系统应用" else info.pkg
        b.tvSize.text = formatBytes(info.cacheBytes)

        var icon = iconCache.get(info.pkg)
        if (icon == null) {
            icon = try {
                ctx.packageManager.getApplicationIcon(info.pkg)
            } catch (_: Throwable) {
                null
            }
            if (icon != null) iconCache.put(info.pkg, icon)
        }
        if (icon != null) b.ivIcon.setImageDrawable(icon) else b.ivIcon.setImageResource(com.deepclean.app.R.drawable.ic_apps)

        b.cbItem.isEnabled = selectable
        b.cbItem.isChecked = selectable && selected.contains(info.pkg)
        b.cbItem.alpha = if (selectable) 1f else 0.3f
        val card = b.root as MaterialCardView
        card.isEnabled = selectable
        card.alpha = if (selectable) 1f else 0.8f
        card.setOnClickListener {
            if (!selectable) return@setOnClickListener
            if (!selected.remove(info.pkg)) selected.add(info.pkg)
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
            onChange()
        }
    }
}
