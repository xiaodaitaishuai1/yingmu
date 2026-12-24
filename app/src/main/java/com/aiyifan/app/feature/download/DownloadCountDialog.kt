package com.aiyifan.app.feature.download

import android.content.Context
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import com.aiyifan.app.core.ui.AppBottomSheetDialog
import com.aiyifan.app.core.ui.RichOptionItem
import com.aiyifan.app.core.ui.setRichOptionsContent

internal fun Context.showDownloadCountDialog(onSelected: () -> Unit) {
    val repository = AppGraph.downloadRepository
    val options = listOf(
        1 to R.string.download_parallel_desc_1,
        2 to R.string.download_parallel_desc_2,
        3 to R.string.download_parallel_desc_3,
        4 to R.string.download_parallel_desc_4,
    )
    AppBottomSheetDialog(this).apply {
        setRichOptionsContent(
            title = getString(R.string.download_parallel_title),
            subtitle = getString(R.string.download_parallel_subtitle),
            items = options.map { (count, descRes) ->
                RichOptionItem(
                    title = getString(R.string.download_parallel_option, count),
                    subtitle = getString(descRes),
                )
            },
            selectedIndex = options.indexOfFirst { it.first == repository.parallelDownloads }.takeIf { it >= 0 },
        ) { index ->
            val chosen = options.getOrNull(index)?.first ?: return@setRichOptionsContent
            repository.setParallelDownloads(chosen)
            onSelected()
        }
    }.show()
}
