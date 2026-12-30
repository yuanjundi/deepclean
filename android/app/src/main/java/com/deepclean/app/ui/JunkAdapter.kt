package com.deepclean.app.ui

import android.content.Context
import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.deepclean.app.R
import com.deepclean.app.databinding.ItemJunkBinding
import com.deepclean.app.databinding.ItemJunkHeaderBinding
import com.deepclean.app.engine.JunkEntry
import com.deepclean.app.engine.JunkKind
import com.deepclean.app.engine.JunkRisk
import com.deepclean.app.util.formatBytes
import com.google.android.material.card.MaterialCardView

sealed class JunkRow {
    data class Header(val title: String) : JunkRow()
    data class Item(val entry: JunkEntry) : JunkRow()
}

class JunkAdapter(
    private val ctx: Context,
    private val rows: List<JunkRow>,
    private val selected: MutableSet<String>,
    private val onToggle: () -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    companion object {
        private const val TYPE_HEADER = 0
        private const val TYPE_ITEM = 1
        private val BG = intArrayOf(
            R.drawable.bg_circle_mint, R.drawable.bg_circle_blue,
            R.drawable.bg_circle_amber, R.drawable.bg_circle_violet
        )
        private val TINT = intArrayOf(
            R.color.icon_tint_mint, R.color.icon_tint_blue,
            R.color.icon_tint_amber, R.color.icon_tint_violet
        )
    }

    private var colorCursor = 0

    class HeaderVH(val b: ItemJunkHeaderBinding) : RecyclerView.ViewHolder(b.root)
    class ItemVH(val b: ItemJunkBinding) : RecyclerView.ViewHolder(b.root)

    override fun getItemViewType(position: Int): Int =
        if (rows[position] is JunkRow.Header) TYPE_HEADER else TYPE_ITEM

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == TYPE_HEADER) {
            HeaderVH(ItemJunkHeaderBinding.inflate(inflater, parent, false))
        } else {
            ItemVH(ItemJunkBinding.inflate(inflater, parent, false))
        }
    }

    override fun getItemCount(): Int = rows.size

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is JunkRow.Header -> (holder as HeaderVH).b.tvHeader.text = row.title
            is JunkRow.Item -> bindItem(holder as ItemVH, row.entry)
        }
    }

    private fun bindItem(holder: ItemVH, e: JunkEntry) {
        val b = holder.b
        val d = e.def
        b.tvTitle.text = d.title
        b.tvDesc.text = d.desc

        val selectable = e.available && e.hasContent

        // 图标配色轮流使用四种主题色
        val idx = colorCursor++ % BG.size
        b.iconWrap.setBackgroundResource(BG[idx])
        b.ivIcon.setColorFilter(ContextCompat.getColor(ctx, TINT[idx]))

        // 徽标
        when {
            !e.available -> {
                b.tvBadge.text = if (d.rootOnly || e.denied) "需 Root" else "不可用"
                b.tvBadge.setBackgroundResource(R.drawable.bg_badge_neutral)
                b.tvBadge.setTextColor(ContextCompat.getColor(ctx, R.color.text_secondary))
            }
            d.risk == JunkRisk.CAREFUL -> {
                b.tvBadge.text = "需确认"
                b.tvBadge.setBackgroundResource(R.drawable.bg_badge_warn)
                b.tvBadge.setTextColor(ContextCompat.getColor(ctx, R.color.icon_tint_amber))
            }
            else -> {
                b.tvBadge.text = if (d.deepOnly) "深度" else "安全"
                b.tvBadge.setBackgroundResource(R.drawable.bg_badge_safe)
                b.tvBadge.setTextColor(ContextCompat.getColor(ctx, R.color.icon_tint_mint))
            }
        }

        b.tvSize.text = if (e.available) formatBytes(e.bytes) else "—"

        b.tvMeta.text = when {
            !e.available -> if (d.rootOnly) "需要 Root 权限" else "当前权限无法访问"
            e.denied -> "当前权限无法访问（需 Root）"
            d.kind == JunkKind.ORPHAN_EXT -> if (e.count > 0) "${e.count} 个残留目录" else "未发现残留"
            e.count > 0 && e.bytes == 0L -> "${e.count} 个空目录"
            e.count > 0 -> "${e.count} 个文件 / 条目"
            else -> "未发现"
        }

        val card = b.root as MaterialCardView
        card.isEnabled = selectable
        card.alpha = if (selectable) 1f else 0.55f
        b.cbItem.isEnabled = selectable
        b.cbItem.alpha = if (selectable) 1f else 0.4f
        b.cbItem.isChecked = selectable && selected.contains(d.id)
        b.cbItem.buttonTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.brand))
        card.setOnClickListener {
            if (!selectable) return@setOnClickListener
            if (!selected.remove(d.id)) selected.add(d.id)
            val pos = holder.adapterPosition
            if (pos != RecyclerView.NO_POSITION) notifyItemChanged(pos)
            onToggle()
        }
    }
}
