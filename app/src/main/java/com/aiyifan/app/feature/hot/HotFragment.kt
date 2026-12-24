package com.aiyifan.app.feature.hot

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.util.Log
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.R
import com.aiyifan.app.core.ui.VideoListAdapter
import com.aiyifan.app.core.ui.ContentStatusKind
import com.aiyifan.app.core.ui.renderContentStatus
import com.aiyifan.app.databinding.FragmentHotBinding
import com.aiyifan.app.feature.video.VideoPlayerActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class HotFragment : Fragment() {
    private var _binding: FragmentHotBinding? = null
    private val binding get() = _binding!!
    private lateinit var adapter: VideoListAdapter
    private var loading = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        _binding = FragmentHotBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        adapter = VideoListAdapter { video ->
            startActivity(VideoPlayerActivity.intent(requireContext(), video.mediaKey))
        }
        binding.hotRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.hotRecycler.adapter = adapter
        loadHot()
    }

    private fun loadHot(refresh: Boolean = false) {
        if (loading) return
        loading = true
        binding.hotNotice.renderContentStatus(null)
        binding.hotSkeleton.isVisible = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val videos = AppGraph.catalogRepository.getHotVideos(refresh)
                adapter.submitList(videos)
                if (videos.isEmpty()) {
                    binding.hotNotice.renderContentStatus(R.string.hot_results_empty, R.string.content_refresh_action, ContentStatusKind.EMPTY) {
                        loadHot(refresh = true)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("HotFragment", "Popular videos failed to load: ${error.javaClass.simpleName}")
                binding.hotNotice.renderContentStatus(R.string.content_load_failed, kind = ContentStatusKind.ERROR) {
                    loadHot(refresh = true)
                }
            } finally {
                loading = false
                _binding?.hotSkeleton?.isVisible = false
            }
        }
    }

    override fun onDestroyView() {
        _binding = null
        super.onDestroyView()
    }
}
