package com.aiyifan.app.feature.home

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.databinding.ItemHomeStatusBinding

enum class HomeStatus { CONTENT, LOADING, OFFLINE, EMPTY, ERROR }

class HomeStatusAdapter(private val onRetry: () -> Unit) : RecyclerView.Adapter<HomeStatusAdapter.Holder>() {
    var status: HomeStatus = HomeStatus.LOADING
        private set

    fun submitStatus(status: HomeStatus) {
        if (this.status == status) return
        val previous = this.status
        this.status = status
        when {
            previous == HomeStatus.CONTENT -> notifyItemInserted(0)
            status == HomeStatus.CONTENT -> notifyItemRemoved(0)
            else -> notifyItemChanged(0)
        }
    }

    override fun getItemCount(): Int = if (status == HomeStatus.CONTENT) 0 else 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Holder(
        ItemHomeStatusBinding.inflate(LayoutInflater.from(parent.context), parent, false),
    )

    override fun onBindViewHolder(holder: Holder, position: Int) = holder.bind(status, onRetry)

    class Holder(private val binding: ItemHomeStatusBinding) : RecyclerView.ViewHolder(binding.root) {
        init {
            binding.homeSkeletonGrid.showSkeletonGrid()
        }

        fun bind(status: HomeStatus, onRetry: () -> Unit) {
            val loading = status == HomeStatus.LOADING
            binding.homeFeedSkeleton.isVisible = loading
            binding.statusContent.isVisible = !loading
            val message = when (status) {
                HomeStatus.OFFLINE -> R.string.home_status_offline
                HomeStatus.EMPTY -> R.string.home_status_empty
                HomeStatus.ERROR -> R.string.content_load_failed
                else -> null
            }
            binding.homeNotice.renderContentStatus(
                message,
                kind = when (status) {
                    HomeStatus.OFFLINE -> ContentStatusKind.OFFLINE
                    HomeStatus.ERROR -> ContentStatusKind.ERROR
                    HomeStatus.EMPTY -> ContentStatusKind.EMPTY
                    else -> null
                },
                detectOffline = false,
                onAction = onRetry.takeIf { status == HomeStatus.OFFLINE || status == HomeStatus.ERROR },
            )
        }
    }
}
