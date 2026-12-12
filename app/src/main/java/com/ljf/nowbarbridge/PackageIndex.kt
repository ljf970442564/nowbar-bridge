package com.ljf.nowbarbridge

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 见过哪些 App 的通知。界面要按「最近活跃」排序列出 App，就得记住这个。
 *
 * 存储：files/packages.json，一个数组，每条 {pkg, title, ts, count}
 * 写入策略：内存里累积，每 [FLUSH_EVERY] 次记录落一次盘，另外界面打开时强制 flush。
 * 进程被杀最多丢几十次更新，可以接受 —— 反正只是给界面排顺序用的。
 */
object PackageIndex {

    private const val FILE_NAME = "packages.json"
    private const val MAX_ENTRIES = 200
    private const val FLUSH_EVERY = 20

    data class Entry(val pkg: String, val title: String, val ts: Long, val count: Int)

    private val map = LinkedHashMap<String, Entry>()
    private var dirty = 0
    private var loaded = false

    fun fileOf(ctx: Context): File = File(ctx.filesDir, FILE_NAME)

    @Synchronized
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        val f = fileOf(ctx)
        if (!f.exists()) return
        runCatching {
            val arr = JSONArray(f.readText())
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val pkg = o.optString("pkg")
                if (pkg.isEmpty()) continue
                map[pkg] = Entry(
                    pkg = pkg,
                    title = o.optString("title"),
                    ts = o.optLong("ts"),
                    count = o.optInt("count")
                )
            }
        }
    }

    @Synchronized
    fun record(ctx: Context, pkg: String, title: String) {
        load(ctx)
        val old = map[pkg]
        map[pkg] = Entry(pkg, title.take(60), System.currentTimeMillis(), (old?.count ?: 0) + 1)
        dirty++
        if (dirty >= FLUSH_EVERY) flushLocked(ctx)
    }

    @Synchronized
    fun flush(ctx: Context) {
        load(ctx)
        flushLocked(ctx)
    }

    /** 包被卸载了就把它从索引里删掉，否则界面会显示成包名 */
    @Synchronized
    fun remove(ctx: Context, pkg: String) {
        load(ctx)
        if (map.remove(pkg) != null) {
            dirty++
            if (dirty >= FLUSH_EVERY) flushLocked(ctx)
        }
    }

    private fun flushLocked(ctx: Context) {
        val arr = JSONArray()
        map.values.sortedByDescending { it.ts }.take(MAX_ENTRIES).forEach { e ->
            arr.put(
                JSONObject()
                    .put("pkg", e.pkg)
                    .put("title", e.title)
                    .put("ts", e.ts)
                    .put("count", e.count)
            )
        }
        runCatching { fileOf(ctx).writeText(arr.toString()) }
        dirty = 0
    }

    /** 按最近活跃倒序 */
    @Synchronized
    fun entries(ctx: Context): List<Entry> {
        load(ctx)
        return map.values.sortedByDescending { it.ts }
    }
}
