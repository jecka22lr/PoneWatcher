package com.example.mlplite

import android.content.Context

object Prefs {
    private const val PREF_NAME = "mlp_keypad_prefs"
    const val KEY_LANG = "lang"
    const val KEY_RES = "resolution"
    const val KEY_SUBS = "subtitles"

    fun getLang(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANG, "VO") ?: "VO"

    fun getRes(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RES, "480p") ?: "480p"

    fun getSubs(ctx: Context): String =
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SUBS, "en") ?: "en"

    fun setPref(ctx: Context, key: String, value: String) {
        ctx.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(key, value)
            .apply()
    }
}
