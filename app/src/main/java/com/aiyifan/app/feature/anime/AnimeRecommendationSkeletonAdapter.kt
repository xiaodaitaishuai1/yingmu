package com.aiyifan.app.feature.anime

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.databinding.ItemAnimeRecommendationSkeletonBinding

internal class AnimeRecommendationSkeletonAdapter : RecyclerView.Adapter<AnimeRecommendationSkeletonAdapter.Holder>() {
    class Holder(binding: ItemAnimeRecommendationSkeletonBinding) : RecyclerView.ViewHolder(binding.root)

    private var visible = false

    fun show(loading: Boolean) {
        if (visible == loading) return
        visible = loading
        if (loading) notifyItemInserted(0) else notifyItemRemoved(0)
    }

    override fun getItemCount() = if (visible) 1 else 0

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val binding = ItemAnimeRecommendationSkeletonBinding.inflate(LayoutInflater.from(parent.context), parent, false)
        binding.animeRecommendationSkeletonGrid.apply {
            configureColumns(R.dimen.anime_grid_poster_min_width, minColumns = 1, maxColumns = 8)
            showSkeletonGrid(
                R.layout.item_anime_poster_skeleton,
                extraRowHeight = resources.getDimensionPixelSize(R.dimen.dp_32),
            )
        }
        return Holder(binding)
    }

    override fun onBindViewHolder(holder: Holder, position: Int) = Unit
}

internal fun AnimePageState<*>.showInitialSkeleton(): Boolean =
    items.isEmpty() && (status == AnimeLoadStatus.LOADING || (status == AnimeLoadStatus.IDLE && nextOffset == 0))
