package com.aiyifan.app.core.model

/**
 * 剧集标题的解析规则，供详情页与下载弹窗共用。
 *
 * 上游有两套命名：
 *  - 番剧（Bangumi）：「1 · 初次相遇」「第 12 集 雨夜里的电话」
 *  - 影视与短剧：「01」「02」，没有剧名
 *
 * 区分「集号」与「剧名」供各选集界面安排布局。
 */
object EpisodeTitles {

    /**
     * 匹配标题开头的集号部分，覆盖「1」「01」「第12集」「EP03」等写法。
     * 捕获组 1 是数字，其余（第/集/EP/分隔符）都属于集号而不是剧名。
     */
    private val ORDINAL_PREFIX = Regex(
        """^\s*(?:第\s*)?(?:(?:ep|e)\.?\s*)?(\d+)\s*(?:集|话|話|回|章|期)?\s*[·:：\-—.、，,]?\s*""",
        RegexOption.IGNORE_CASE,
    )

    /** 画质串：「576P」「1080P」「4K」这类是分辨率，不是集号。 */
    private val RESOLUTION = Regex("""^\s*(?:\d{3,4}\s*p|\d{1,4}\s*k)\s*$""", RegexOption.IGNORE_CASE)

    /** 排序时保留番剧小数集号，沿用选集界面的标题前缀和画质判定。 */
    fun sortNumber(title: String): java.math.BigDecimal? {
        if (RESOLUTION.matches(title)) return null
        val digits = ORDINAL_PREFIX.find(title)?.groups?.get(1) ?: return null
        val suffix = title.substring(digits.range.last + 1)
        val fraction = if (suffix.startsWith('.')) suffix.drop(1).takeWhile(Char::isDigit) else ""
        return if (fraction.isEmpty()) digits.value.toBigDecimalOrNull()
        else "${digits.value}.$fraction".toBigDecimalOrNull()
    }

    /**
     * 集号：优先取标题里的数字；标题里没有时用条目在列表中的位置 [position]。
     *
     * 不能拿记录 ID 兜底：那是数据库主键，截断后会出现「16」「31」这种无意义数字。
     */
    fun number(title: String, position: Int? = null): String? {
        // 电影的上游 episodeTitle 常常就是画质串，取出来的「576」不是集号。
        val digits = if (RESOLUTION.matches(title)) null
            else ORDINAL_PREFIX.find(title)?.groupValues?.get(1)?.toIntOrNull()
        val ordinal = digits ?: position?.plus(1)?.takeIf { it > 0 }
        return ordinal?.toString()?.padStart(2, '0')
    }

    /** 剧名：去掉集号后剩下的部分；只剩集号或画质串时返回空串。 */
    fun title(title: String): String {
        if (RESOLUTION.matches(title)) return ""
        return ORDINAL_PREFIX.replace(title, "").trim()
    }

    /** 集号和画质串已由 title() 去除。中英文等含文字的标题均可用于选集。 */
    fun hasTitle(title: String): Boolean = title(title).any(Char::isLetter)

    /** 网格单元格只放集号，并限制长度避免撑破格子。 */
    fun cellLabel(title: String, position: Int? = null): String =
        (number(title, position) ?: title).take(4)
}
