package com.aiyifan.app.feature.tv

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.ui.PressFeedbackTier
import com.aiyifan.app.core.ui.StaggeredEntranceAnimator
import com.aiyifan.app.core.ui.attachPressFeedback
import com.aiyifan.app.core.ui.cancelStaggeredEntrance
import com.aiyifan.app.core.ui.clipToRoundedOutline
import com.aiyifan.app.core.ui.isMotionEnabled
import com.bumptech.glide.Glide
import com.bumptech.glide.request.target.DrawableImageViewTarget

internal class TvBrowsePoster(context: Context, width: Int) : LinearLayout(context) {
    private val poster = FrameLayout(context)
    private val image = ImageView(context)
    private val caption = context.cinemaText(14)
    private val progress = View(context)
    private val retry = context.cinemaText(12, true)
    private val coverWidth = width - context.cinemaDp(20)
    private val ring = GradientDrawable().apply {
        cornerRadius = context.cinemaDp(15).toFloat()
        setStroke(context.cinemaDp(3), context.getColor(R.color.accent))
    }

    init {
        orientation = VERTICAL
        isFocusable = true
        isFocusableInTouchMode = true
        if (android.os.Build.VERSION.SDK_INT >= 26) setDefaultFocusHighlightEnabled(false)
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, context.cinemaDp(8), 0, context.cinemaDp(6))
        poster.clipToRoundedOutline(context.cinemaDp(14).toFloat())
        poster.setBackgroundColor(0xff22252e.toInt())
        addView(poster, coverWidth, coverWidth * 3 / 2)
        image.scaleType = ImageView.ScaleType.CENTER_CROP
        poster.addView(image, -1, -1)
        progress.setBackgroundColor(context.getColor(R.color.accent))
        poster.addView(progress, FrameLayout.LayoutParams(0, context.cinemaDp(4), Gravity.BOTTOM))
        retry.apply {
            gravity = Gravity.CENTER
            maxLines = 3
            setText(R.string.tv_browse_image_retry)
            setTextColor(Color.WHITE)
            setBackgroundColor(context.getColor(R.color.destructive_fill_deep))
        }
        poster.addView(retry, FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        caption.gravity = Gravity.CENTER
        addView(caption, coverWidth, context.cinemaDp(30))
        attachPressFeedback(PressFeedbackTier.CARD)
    }

    fun bind(card: TvBrowseCard, focus: () -> Unit, open: () -> Unit) {
        caption.text = card.video.title
        progress.layoutParams = progress.layoutParams.apply { width = ((card.progress ?: 0f) * coverWidth).toInt() }
        fun load() {
            retry.isVisible = false
            Glide.with(image).load(card.video.coverUrl).centerCrop().override(coverWidth.coerceAtMost(360), (coverWidth * 3 / 2).coerceAtMost(540))
                .into(object : DrawableImageViewTarget(image) {
                    override fun onLoadFailed(errorDrawable: android.graphics.drawable.Drawable?) {
                        super.onLoadFailed(errorDrawable)
                        retry.isVisible = true
                    }
                })
        }
        load()
        setOnKeyListener { _, key, event ->
            if (key != KeyEvent.KEYCODE_MENU || !retry.isVisible) false
            else true.also { if (event.action == KeyEvent.ACTION_DOWN) load() }
        }
        setOnClickListener { open() }
        fun highlight(active: Boolean) {
            poster.foreground = if (active) ring else null
            caption.setTextColor(if (active) Color.WHITE else 0xffc9cdd5.toInt())
            val scale = if (active) 1.055f else 1f
            poster.animate().scaleX(scale).scaleY(scale)
                .setDuration(if (isMotionEnabled(context)) 130 else 0).start()
        }
        highlight(isFocused)
        setOnFocusChangeListener { _, active ->
            highlight(active)
            if (active) focus()
        }
    }
}

internal class TvBrowseGrid(
    private val width: Int,
    private val focus: (Int) -> Unit,
    private val open: (TvBrowseCard) -> Unit,
    private val more: () -> Unit,
) : RecyclerView.Adapter<TvBrowseGrid.Holder>() {
    class Holder(view: View) : RecyclerView.ViewHolder(view)
    val cards = mutableListOf<TvBrowseCard>()
    var footer: Int? = null
        set(value) {
            val old = field
            field = value
            when {
                old == null && value != null -> notifyItemInserted(cards.size)
                old != null && value == null -> notifyItemRemoved(cards.size)
                old != value -> notifyItemChanged(cards.size)
            }
        }
    private val entrance = StaggeredEntranceAnimator()

    fun append(items: List<TvBrowseCard>) {
        val start = cards.size
        cards.addAll(items)
        notifyItemRangeInserted(start, items.size)
    }

    override fun getItemCount() = cards.size + if (footer == null) 0 else 1
    override fun getItemViewType(position: Int) = if (position == cards.size) 1 else 0
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        if (viewType == 0) TvBrowsePoster(parent.context, width)
        else parent.context.cinemaButton("", click = more),
    )

    override fun onBindViewHolder(holder: Holder, position: Int) {
        val view = holder.itemView
        if (view is TvBrowsePoster) {
            val card = cards[position]
            view.bind(card, { focus(position) }, { open(card) })
            entrance.animateIfNeeded(view, position)
        } else {
            (view as android.widget.TextView).setText(checkNotNull(footer))
        }
    }

    override fun onViewRecycled(holder: Holder) {
        holder.itemView.cancelStaggeredEntrance()
    }
}
