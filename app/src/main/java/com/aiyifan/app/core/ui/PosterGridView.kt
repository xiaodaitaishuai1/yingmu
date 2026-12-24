package com.aiyifan.app.core.ui

import android.content.Context
import android.graphics.Canvas
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.LayoutRes
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import kotlin.math.roundToInt

class PosterGridView(context: Context, attrs: AttributeSet) : RecyclerView(context, attrs) {
    private var minCardWidth = resources.getDimensionPixelSize(R.dimen.home_video_card_min_width)
    private var minColumns = 3
    private var maxColumns = 6
    private val edgeFade = VerticalEdgeFade(
        viewport = this,
        topHeight = resources.getDimension(R.dimen.vertical_fade_top),
        bottomHeight = resources.getDimension(R.dimen.vertical_fade_bottom_subpage),
    )

    internal fun setRootDockBottomFade(enabled: Boolean) {
        edgeFade.updateBottomHeight(
            resources.getDimension(
                if (enabled) R.dimen.vertical_fade_bottom_root else R.dimen.vertical_fade_bottom_subpage
            )
        )
        invalidate()
    }

    internal fun configureColumns(minWidth: Int, minColumns: Int, maxColumns: Int) {
        minCardWidth = resources.getDimensionPixelSize(minWidth)
        this.minColumns = minColumns
        this.maxColumns = maxColumns
    }

    internal fun showSkeletonGrid(
        @LayoutRes itemLayout: Int = R.layout.item_poster_skeleton,
        cardMargin: Int = R.dimen.dp_5,
        extraRowHeight: Int = 0,
    ) {
        layoutManager = object : GridLayoutManager(context, minColumns) {
            override fun canScrollVertically() = false
        }
        isNestedScrollingEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        itemAnimator = null
        adapter = PosterSkeletonAdapter(itemLayout, resources.getDimensionPixelSize(cardMargin), extraRowHeight)
    }

    override fun dispatchDraw(canvas: Canvas) {
        edgeFade.draw(canvas) { super.dispatchDraw(canvas) }
    }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val availableWidth = MeasureSpec.getSize(widthSpec) - paddingLeft - paddingRight
        val columns = gridSpansFor(availableWidth, minCardWidth, minColumns, maxColumns)
        (layoutManager as? GridLayoutManager)?.spanCount = columns
        val skeleton = adapter as? PosterSkeletonAdapter
        val resolvedHeightSpec = if (skeleton != null && MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED) {
            MeasureSpec.makeMeasureSpec(resources.displayMetrics.heightPixels, MeasureSpec.EXACTLY)
        } else heightSpec
        skeleton?.fitViewport(columns, availableWidth, MeasureSpec.getSize(resolvedHeightSpec) - paddingTop)
        super.onMeasure(widthSpec, resolvedHeightSpec)
    }
}

private class PosterSkeletonAdapter(
    @param:LayoutRes private val itemLayout: Int,
    private val cardMargin: Int,
    private val extraRowHeight: Int,
) : RecyclerView.Adapter<PosterSkeletonAdapter.Holder>() {
    class Holder(view: View) : RecyclerView.ViewHolder(view)

    private var count = 0

    fun fitViewport(columns: Int, width: Int, height: Int) {
        val posterWidth = (width / columns - cardMargin * 2).coerceAtLeast(1)
        val rowHeight = (posterWidth * 1.5f).roundToInt() + cardMargin * 2 + extraRowHeight
        val rows = (height.coerceAtLeast(0) + rowHeight - 1) / rowHeight
        val previous = count
        count = rows * columns
        when {
            count > previous -> notifyItemRangeInserted(previous, count - previous)
            count < previous -> notifyItemRangeRemoved(count, previous - count)
        }
    }

    override fun getItemCount() = count

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder =
        Holder(LayoutInflater.from(parent.context).inflate(itemLayout, parent, false))

    override fun onBindViewHolder(holder: Holder, position: Int) = Unit
}
