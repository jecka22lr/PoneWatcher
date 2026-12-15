package com.example.mlplite

import android.content.Context
import android.graphics.Color

object Prefs {
    private const val PREFS_NAME = "mlp_lite_prefs"

    const val KEY_LANG = "lang"
    const val KEY_RES = "res"
    const val KEY_SUBS = "subs"
    const val KEY_SUB_SIZE = "sub_size_sp"
    const val KEY_SUB_COLOR = "sub_color"
    const val KEY_SUB_ALPHA = "sub_alpha"
    const val KEY_BG_PLAY = "bg_play"

    fun getLang(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LANG, "VO") ?: "VO"

    fun getRes(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_RES, "480p") ?: "480p"

    fun getSubs(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_SUBS, "en") ?: "en"

    fun getSubSizeSp(context: Context): Float =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getFloat(KEY_SUB_SIZE, 16f)

    fun getSubColor(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SUB_COLOR, Color.WHITE)

    fun getSubAlpha(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_SUB_ALPHA, 0xCC)

    fun isBgPlayEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_BG_PLAY, false)

    fun setPref(context: Context, key: String, value: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putString(key, value).apply()
    }

    fun setSubSizeSp(context: Context, sizeSp: Float) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putFloat(KEY_SUB_SIZE, sizeSp).apply()
    }

    fun setSubColor(context: Context, color: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_SUB_COLOR, color).apply()
    }

    fun setSubAlpha(context: Context, alpha: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_SUB_ALPHA, alpha.coerceIn(0x00, 0xFF)).apply()
    }

    fun setBgPlayEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_BG_PLAY, enabled).apply()
    }
}package com.example.mlplite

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
