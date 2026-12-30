package com.alo.downloader.platform

import android.content.Context

class AndroidAppStrings(private val context: Context) : AppStrings {
    // The resources add formatting only when there are arguments: a text may hold a plain %.
    override fun get(id: Int, vararg args: Any): String =
        if (args.isEmpty()) context.getString(id) else context.getString(id, *args)

    override fun plural(id: Int, count: Int, vararg args: Any): String =
        if (args.isEmpty()) context.resources.getQuantityString(id, count) else context.resources.getQuantityString(id, count, *args)
}
