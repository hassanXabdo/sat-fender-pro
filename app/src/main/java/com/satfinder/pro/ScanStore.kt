package com.satfinder.pro

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/** قائمة الترددات المحفوظة + دمج المكرر. */
object ScanStore {
    /** نفس القطبية وفرق صغير = نفس التردد (الترددات العريضة تقفل على مدى أوسع). */
    fun same(a: SearchItem, b: SearchItem, tol: Int) =
        a.pol == b.pol && abs(a.freq - b.freq) <= maxOf(tol, minOf(a.sr, b.sr) / 2000)

    /** يضيف العنصر، ويحتفظ بالأعلى جودة من المكررات. */
    fun merge(list: List<SearchItem>, item: SearchItem, tol: Int): List<SearchItem> {
        val dups = list.filter { same(it, item, tol) }
        if (dups.any { it.q >= item.q }) return list
        return (list - dups.toSet() + item).sortedBy { it.freq }
    }

    private fun prefs(c: Context) = c.getSharedPreferences("satfinder_saved", Context.MODE_PRIVATE)

    fun load(c: Context, sat: String): List<SearchItem> = runCatching {
        val a = JSONArray(prefs(c).getString(sat, "[]"))
        (0 until a.length()).map {
            val o = a.getJSONObject(it)
            SearchItem(o.getInt("f"), o.getInt("sr"), o.getString("p"), o.getInt("q"), o.getInt("s"), true)
        }
    }.getOrDefault(emptyList())

    fun save(c: Context, sat: String, list: List<SearchItem>) {
        val a = JSONArray()
        list.forEach { a.put(JSONObject().put("f", it.freq).put("sr", it.sr).put("p", it.pol).put("q", it.q).put("s", it.s)) }
        prefs(c).edit().putString(sat, a.toString()).apply()
    }
}
