package io.nisfeb.reins.urbit

import android.content.Context

/** Android [Prefs] in SharedPreferences. */
class AndroidPrefs(context: Context) : Prefs {
    private val prefs = context.getSharedPreferences("reins-prefs", Context.MODE_PRIVATE)
    override fun get(key: String): String? = prefs.getString(key, null)
    override fun put(key: String, value: String) { prefs.edit().putString(key, value).apply() }
}
