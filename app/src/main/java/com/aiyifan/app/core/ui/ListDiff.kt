package com.aiyifan.app.core.ui

import androidx.recyclerview.widget.DiffUtil

internal fun <T> calculateListDiff(
    previous: List<T>,
    updated: List<T>,
    sameItem: (T, T) -> Boolean,
    sameContents: (Int, Int) -> Boolean = { old, new -> previous[old] == updated[new] },
): DiffUtil.DiffResult = DiffUtil.calculateDiff(object : DiffUtil.Callback() {
    override fun getOldListSize(): Int = previous.size

    override fun getNewListSize(): Int = updated.size

    override fun areItemsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
        sameItem(previous[oldItemPosition], updated[newItemPosition])

    override fun areContentsTheSame(oldItemPosition: Int, newItemPosition: Int): Boolean =
        sameContents(oldItemPosition, newItemPosition)
})
