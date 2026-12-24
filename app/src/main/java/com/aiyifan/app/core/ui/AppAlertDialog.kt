package com.aiyifan.app.core.ui

import android.content.Context
import com.aiyifan.app.R
import com.google.android.material.dialog.MaterialAlertDialogBuilder

internal fun Context.appAlertDialog(): MaterialAlertDialogBuilder =
    MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_Aiyifan_AlertDialog)
