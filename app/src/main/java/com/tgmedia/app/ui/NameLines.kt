package com.tgmedia.app.ui

import com.tgmedia.app.BuildConfig

/** Lines for a group or episode name: the admin app shows all of it. */
fun nameLines(normal: Int): Int = if (BuildConfig.FLAVOR == "admin") Int.MAX_VALUE else normal
