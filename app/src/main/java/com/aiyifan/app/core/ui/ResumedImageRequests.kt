package com.aiyifan.app.core.ui

import androidx.fragment.app.Fragment
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import com.bumptech.glide.Glide
import com.bumptech.glide.RequestManager
import com.bumptech.glide.manager.Lifecycle as GlideLifecycle
import com.bumptech.glide.manager.LifecycleListener

/** Retained tabs stay STARTED even when hidden. Glide should only run for the resumed view. */
internal fun Fragment.resumedImageRequests(): RequestManager {
    val context = requireContext()
    return RequestManager(
        Glide.get(context),
        ResumedGlideLifecycle(viewLifecycleOwner),
        { emptySet() },
        context,
    )
}

private class ResumedGlideLifecycle(owner: LifecycleOwner) : GlideLifecycle, DefaultLifecycleObserver {
    private val lifecycle = owner.lifecycle
    private val listeners = mutableSetOf<LifecycleListener>()

    init {
        lifecycle.addObserver(this)
    }

    override fun addListener(listener: LifecycleListener) {
        listeners.add(listener)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) listener.onStart()
        else listener.onStop()
    }

    override fun removeListener(listener: LifecycleListener) {
        listeners.remove(listener)
    }

    override fun onResume(owner: LifecycleOwner) {
        listeners.toList().forEach { it.onStart() }
    }

    override fun onPause(owner: LifecycleOwner) {
        listeners.toList().forEach { it.onStop() }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        listeners.toList().forEach { it.onDestroy() }
        listeners.clear()
        lifecycle.removeObserver(this)
    }
}
