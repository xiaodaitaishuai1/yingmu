package com.aiyifan.app.feature.navigation

import com.aiyifan.app.core.startup.AppMode
import com.aiyifan.app.core.startup.StartupSession
import com.aiyifan.app.feature.startup.StartupActivity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.data.remote.NavigationChannel
import com.aiyifan.app.core.data.remote.SHORT_DRAMA_CHANNEL_ID
import com.aiyifan.app.core.ui.PosterGridView
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.ui.applySystemBarsPadding
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.core.ui.setupEdgeToEdge
import com.aiyifan.app.databinding.ActivityNavigationBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class NavigationActivity : AppCompatActivity() {
    private lateinit var binding: ActivityNavigationBinding
    private lateinit var tagsAdapter: NavigationCategoryAdapter
    private lateinit var railAdapter: NavigationCategoryAdapter
    private var channels: List<NavigationChannel> = emptyList()
    private var selectedId: String? = null
    private var loading = false
    private val repository = AppGraph.channelNavigationRepository
    private val shortDrama by lazy { intent.getBooleanExtra(EXTRA_SHORT_DRAMA, false) }
    private val requiredChannelId get() = SHORT_DRAMA_CHANNEL_ID.takeIf { shortDrama }

    override fun onCreate(savedInstanceState: Bundle?) {
        if (StartupSession.mode != AppMode.ONLINE) {
            super.onCreate(null)
            StartupActivity.restart(this)
            return
        }
        super.onCreate(savedInstanceState)
        setupEdgeToEdge()
        selectedId = savedInstanceState?.getString("selectedChannel")
        binding = ActivityNavigationBinding.inflate(layoutInflater)
        setContentView(binding.root)
        binding.root.applySystemBarsPadding(left = true, right = true, bottom = true)
        binding.navigationToolbar.applySystemBarsPadding(top = true, growHeight = true)
        binding.navigationBackButton.setOnClickListener { finish() }
        tagsAdapter = NavigationCategoryAdapter { index ->
            val channel = channels.firstOrNull { it.id == selectedId } ?: return@NavigationCategoryAdapter
            startActivity(NavigationResultsActivity.intent(this, channel, channel.tags[index]))
        }
        railAdapter = NavigationCategoryAdapter(rail = true) { selectChannel(it) }
        binding.navigationRailRecycler.layoutManager = LinearLayoutManager(this)
        binding.navigationRailRecycler.adapter = railAdapter
        binding.navigationRecycler.setupTagGrid()
        binding.navigationRecycler.adapter = tagsAdapter
        binding.navigationTitle.setText(if (shortDrama) R.string.catalog_short_drama else R.string.catalog_navigation)
        val cached = scoped(repository.cachedChannels())
        when {
            cached.isNotEmpty() -> renderChannels(cached)
            intent.getBooleanExtra(EXTRA_FROM_HOME, false) -> showEmpty(R.string.navigation_empty)
            else -> loadCategories()
        }
    }

    private fun PosterGridView.setupTagGrid() {
        configureColumns(R.dimen.navigation_tag_min_width, minColumns = 2, maxColumns = 6)
        layoutManager = GridLayoutManager(context, 2)
    }

    private fun selectChannel(index: Int) {
        val channel = channels[index]
        selectedId = channel.id
        railAdapter.submitList(channels.map { it.name }, index)
        tagsAdapter.submitList(channel.tags.map { it.name })
        binding.navigationRecycler.scrollToPosition(0)
    }

    private fun loadCategories() {
        if (loading) return
        loading = true
        binding.navigationRailRecycler.isVisible = false
        binding.navigationRecycler.isVisible = false
        if (binding.navigationRailSkeleton.adapter == null) {
            binding.navigationRailSkeleton.layoutManager = LinearLayoutManager(this)
            binding.navigationRailSkeleton.adapter = NavigationSkeletonAdapter(6, R.dimen.dp_44)
            binding.navigationTagSkeleton.setupTagGrid()
            binding.navigationTagSkeleton.adapter = NavigationSkeletonAdapter(24, R.dimen.dp_52)
            binding.navigationRailSkeleton.isNestedScrollingEnabled = false
            binding.navigationTagSkeleton.isNestedScrollingEnabled = false
        }
        binding.navigationSkeleton.isVisible = true
        binding.navigationEmptyState.renderContentStatus(null)
        lifecycleScope.launch {
            try {
                renderChannels(scoped(repository.loadChannels(requiredChannelId)))
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                Log.w("NavigationActivity", "Navigation categories failed to load: ${error.javaClass.simpleName}")
                showEmpty(R.string.navigation_load_failed)
            } finally {
                loading = false
                binding.navigationSkeleton.isVisible = false
            }
        }
    }

    private fun scoped(items: List<NavigationChannel>) =
        if (shortDrama) items.filter { it.id == requiredChannelId } else items

    private fun renderChannels(items: List<NavigationChannel>) {
        channels = items
        binding.navigationRailRecycler.isVisible = channels.isNotEmpty()
        binding.navigationRecycler.isVisible = channels.isNotEmpty()
        if (channels.isEmpty()) showEmpty(R.string.navigation_empty)
        else selectChannel(channels.indexOfFirst { it.id == selectedId }.coerceAtLeast(0))
    }

    private fun showEmpty(message: Int) {
        binding.navigationRailRecycler.isVisible = false
        binding.navigationRecycler.isVisible = false
        binding.navigationEmptyState.renderContentStatus(
            message,
            actionLabel = if (message == R.string.navigation_empty) R.string.content_refresh_action else R.string.navigation_retry,
            kind = if (message == R.string.navigation_empty) ContentStatusKind.EMPTY else ContentStatusKind.ERROR,
            onAction = ::loadCategories,
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("selectedChannel", selectedId)
        super.onSaveInstanceState(outState)
    }

    companion object {
        private const val EXTRA_FROM_HOME = "fromHome"
        private const val EXTRA_SHORT_DRAMA = "shortDrama"

        internal fun fromHome(context: Context) =
            Intent(context, NavigationActivity::class.java).putExtra(EXTRA_FROM_HOME, true)

        internal fun fromShortDrama(context: Context) =
            Intent(context, NavigationActivity::class.java).putExtra(EXTRA_SHORT_DRAMA, true)
    }
}

private class NavigationSkeletonAdapter(
    private val count: Int,
    @param:androidx.annotation.DimenRes private val rowHeight: Int,
) : RecyclerView.Adapter<NavigationSkeletonAdapter.Holder>() {
    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_navigation_category_skeleton, parent, false)
        view.layoutParams.height = parent.resources.getDimensionPixelSize(rowHeight)
        return Holder(view)
    }

    override fun getItemCount() = count

    override fun onBindViewHolder(holder: Holder, position: Int) = Unit

    class Holder(view: View) : RecyclerView.ViewHolder(view)
}
