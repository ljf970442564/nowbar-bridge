package com.ljf.onex

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 转发规则引擎。
 *
 * 规则来源有两条，按优先级：
 *   1. filesDir/rules.json —— 用户可编辑的副本，存在就用它
 *   2. assets/rules.json  —— 内置默认值，开箱可用
 *
 * 判定顺序（先命中先返回）：
 *   跳过包名 → 转发包名 → 跳过关键词 → 转发关键词 → 默认不转发
 *
 * 默认不转发是刻意的：实时窗只有一个位置，宁缺勿滥。
 */
object RuleEngine {

    private const val FILE_NAME = "rules.json"

    data class Decision(val forward: Boolean, val reason: String)

    private class Rules(
        val version: Int,
        val source: String,
        val forwardPackages: Set<String>,
        val skipPackages: Set<String>,
        val forwardKeywords: List<String>,
        val skipKeywords: List<String>,
        val valuePatterns: List<Regex>,
        val shortTextPatterns: List<Regex>
    )

    /**
     * 胶囊短文本的默认抽取规则，按顺序取第一个命中：时间 > 距离 > 状态词。
     * 规则的 shortTextPatterns 为空时用这一份，所以旧规则文件不写这个字段也不会退化。
     */
    private val DEFAULT_SHORT_PATTERNS = listOf(
        Regex("""\d+\s*小时(?:\s*\d+\s*分)?|\d+\s*分钟|\d+\s*秒钟?"""),
        Regex("""\d+(?:\.\d+)?\s*(?:公里|千米|米)"""),
        Regex("""配送中|派送中|送达中|取餐中|制作中|备餐中|通话中|播放中|导航中|行驶中|下载中|安装中|排队中|检票中|候车中|等待中|登机中""")
    )

    /** 胶囊短文本抽取用的模式（规则里没写就用默认） */
    fun shortPatterns(): List<Regex> {
        val fromRules = rules?.shortTextPatterns.orEmpty()
        return if (fromRules.isNotEmpty()) fromRules else DEFAULT_SHORT_PATTERNS
    }

    @Volatile
    private var rules: Rules? = null

    @Volatile
    private var loadedMtime: Long = -1L

    /** 规则文件路径：优先用户副本 */
    fun userFileOf(ctx: Context): File = File(ctx.filesDir, FILE_NAME)

    fun sourceLabel(): String = rules?.source ?: "未加载"

    fun ruleVersion(): Int = rules?.version ?: 0

    /**
     * 用户副本不存在时，把内置默认规则写出去一份，之后就可以直接编辑这个文件。
     * 返回写入后的文件对象（失败返回 null）。
     */
    fun materializeUserCopy(ctx: Context): File? {
        val target = userFileOf(ctx)
        if (target.exists()) return target
        return try {
            ctx.assets.open(FILE_NAME).use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            target
        } catch (_: Exception) {
            null
        }
    }

    /** 每次判定前调用；只有文件真的变了才重新解析 */
    fun ensureLoaded(ctx: Context) {
        val f = userFileOf(ctx)
        val stamp = if (f.exists()) f.lastModified() else -2L
        if (rules != null && stamp == loadedMtime) return
        synchronized(this) {
            if (rules != null && stamp == loadedMtime) return
            val parsed = if (f.exists()) runCatching { parse(f.readText(), "用户规则") }.getOrNull() else null
            rules = parsed ?: runCatching {
                ctx.assets.open(FILE_NAME).use { parse(it.bufferedReader().readText(), "内置规则") }
            }.getOrNull()
            loadedMtime = stamp
        }
    }

    private fun parse(text: String, source: String): Rules {
        val root = JSONObject(text)
        return Rules(
            version = root.optInt("version", 1),
            source = source,
            forwardPackages = root.stringSet("forwardPackages"),
            skipPackages = root.stringSet("skipPackages"),
            forwardKeywords = root.stringList("forwardKeywords"),
            skipKeywords = root.stringList("skipKeywords"),
            valuePatterns = root.stringList("valuePatterns").mapNotNull {
                runCatching { Regex(it) }.getOrNull()
            },
            shortTextPatterns = root.stringList("shortTextPatterns").mapNotNull {
                runCatching { Regex(it) }.getOrNull()
            }
        )
    }

    private fun JSONObject.stringSet(key: String): Set<String> {
        val arr: JSONArray = optJSONArray(key) ?: return emptySet()
        return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }.toSet()
    }

    private fun JSONObject.stringList(key: String): List<String> {
        val arr: JSONArray = optJSONArray(key) ?: return emptyList()
        return (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    }

    /**
     * @param perAppOverride 每 App 的手动开关；true 强制转发，false 强制不转发，null 交给规则
     */
    fun decide(ctx: Context, pkg: String, title: String, text: String, perAppOverride: Boolean?): Decision {
        ensureLoaded(ctx)
        if (perAppOverride == true) return Decision(true, "手动开启")
        if (perAppOverride == false) return Decision(false, "手动关闭")

        val r = rules ?: return Decision(false, "规则未加载")
        if (pkg in r.skipPackages) return Decision(false, "跳过包名")
        if (pkg in r.forwardPackages) return Decision(true, "转发包名")

        val haystack = (title + " " + text).lowercase()
        r.skipKeywords.firstOrNull { haystack.contains(it.lowercase()) }?.let {
            return Decision(false, "跳过关键词：$it")
        }
        r.forwardKeywords.firstOrNull { haystack.contains(it.lowercase()) }?.let {
            return Decision(true, "转发关键词：$it")
        }
        return Decision(false, "未命中规则")
    }

    /**
     * 内容是不是「值得一眼看到」的高价值信息：验证码、取件码、车牌、检票口、登机口、座位号。
     * 这条和「进行中」是并列的两层判据 —— 一次性信息也可能值得上岛。
     */
    fun matchesValue(title: CharSequence, text: CharSequence): Boolean {
        val r = rules ?: return false
        if (r.valuePatterns.isEmpty()) return false
        val hay = "$title $text"
        return r.valuePatterns.any { it.containsMatchIn(hay) }
    }

    /** 被规则显式排除的原因；null 表示没被排除 */
    fun skipReason(pkg: String, title: CharSequence, text: CharSequence): String? {
        val r = rules ?: return null
        if (pkg in r.skipPackages) return "跳过包名"
        val hay = "$title $text".lowercase()
        r.skipKeywords.firstOrNull { hay.contains(it.lowercase()) }?.let { return "跳过关键词：$it" }
        return null
    }

    /** 白名单里的包：即使不是「进行中」也强制放行 */
    fun isForceForward(pkg: String): Boolean = rules?.forwardPackages?.contains(pkg) == true

    /** 供界面显示：规则层面会不会拦这个 App */
    fun isAllowedByRules(pkg: String, title: CharSequence, text: CharSequence): Boolean =
        skipReason(pkg, title, text) == null

    /** 规则文件被外部改写后强制重读（导入、或绑定文件内容变了） */
    fun forceReload(ctx: Context) {
        synchronized(this) {
            rules = null
            loadedMtime = -1L
        }
        ensureLoaded(ctx)
    }
}
