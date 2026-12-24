package com.aiyifan.app.core.data

import java.text.Normalizer
import java.util.Locale

/**
 * 提取影视与短剧的系列词干、推断系列关联关系（前作/续集/番外/剧场版/同系列），
 * 并拆解核心主创用于同主创关联召回。
 */
internal object SeriesTitleExtractor {
    private val TRAILING_BRACKET_NOISE = Regex(
        """[\s]*(?:[\(（\[【](?:国语|粤语|英语|日语|韩语|中字|双语|原声|配音|普通话|台配|4K|1080[Pp]|HD|BD|超清|高清|蓝光|完结|全集|未删减|导演剪辑|加长|修复|重制)[^\)）\]】]*[\)）\]】])+\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_EDITION_NOISE = Regex(
        """[\s·:：-]*(?:国语版|粤语版|英语版|原声版|配音版|普通话版|未删减版|超清版|高清版|4K版)\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val SEASON_SUFFIX = Regex(
        """[\s·:：-]*(?:第\s*[一二三四五六七八九十百零两0-9]+\s*[季部章篇辑期]|Season\s*\d+|Part\s*\d+|S\d{1,2})\s*$""",
        RegexOption.IGNORE_CASE,
    )
    private val ROMAN_SUFFIX = Regex("""[\s·:：-]*(?:[ⅠⅡⅢⅣⅤⅥⅦⅧⅨⅩ]|(?<=\s)(?:II|III|IV|V|VI))\s*$""")
    private val TRAILING_NUMBER_SUFFIX = Regex("""^(.{2,}?[\u4e00-\u9fa5A-Za-z])\s*([1-9]|1[0-9]|20)$""")
    private val TRAILING_SPINOFF_SUFFIX = Regex(
        """[\s·:：-]*(?:前传|外传|后传|番外篇?|特别篇|总集篇|剧场版|大电影|电影版).*$""",
    )
    private val COLON_SPLIT = Regex("""^(.{2,}?)\s*[：:]\s*.+$""")
    private val ZHI_SPLIT = Regex("""^([\u4e00-\u9fa5]{3,8})之[\u4e00-\u9fa5]{2,}.*$""")

    private val GENERIC_STEMS = setOf(
        "电影", "电视剧", "短剧", "微短剧", "动漫", "动画", "番剧", "综艺", "纪录片",
        "剧场版", "特别篇", "番外篇", "总集篇", "大结局", "全集", "正片", "预告",
        "第一季", "第二季", "第三季", "第四季", "未命名",
    )
    private val INVALID_CREATORS = setOf("未知", "暂无", "佚名", "群演", "不详", "内详", "无", "null", "N/A")
    private val CREATOR_SEPARATORS = charArrayOf(',', '，', '、', '/', '|', '·', ';', '；')

    private val CONTINUATION_HEAD = Regex(
        """^(?:[\s·:：-]+.+|第\s*[一二三四五六七八九十百零两0-9]+\s*[季部章篇辑期].*|(?:Season|Part|S)\s*\d+.*|(?:[1-9]|1[0-9]|20)(?:$|[\s·:：之篇部季版].*)|[ⅠⅡⅢⅣⅤⅥⅦⅧⅨⅩ].*|(?:前传|外传|后传|续集|番外|特别篇|总集篇|剧场版|大电影|电影版|动画版|真人版).*)$""",
        RegexOption.IGNORE_CASE,
    )

    fun cleanTitle(raw: String): String {
        var current = Normalizer.normalize(raw, Normalizer.Form.NFKC).trim()
        current = current.replace(TRAILING_BRACKET_NOISE, "").trim()
        current = current.replace(TRAILING_EDITION_NOISE, "").trim()
        return current
    }

    fun extractStem(rawTitle: String): String? {
        val cleaned = cleanTitle(rawTitle)
        if (cleaned.isEmpty()) return null
        var candidate = cleaned
            .replace(SEASON_SUFFIX, "")
            .replace(TRAILING_SPINOFF_SUFFIX, "")
            .replace(ROMAN_SUFFIX, "")
            .trim()

        TRAILING_NUMBER_SUFFIX.matchEntire(candidate)?.let { match ->
            candidate = match.groupValues[1].trim()
        }
        COLON_SPLIT.matchEntire(candidate)?.let { match ->
            val prefix = match.groupValues[1].trim()
            if (isValidStem(prefix)) candidate = prefix
        }
        ZHI_SPLIT.matchEntire(candidate)?.let { match ->
            val prefix = match.groupValues[1].trim()
            if (isValidStem(prefix)) candidate = prefix
        }
        return candidate.takeIf(::isValidStem)
    }

    /**
     * 判断候选影片是否与当前影片同属一个系列；若属于同系列，返回用于卡片角标的关系标签，否则返回 null。
     */
    fun matchSeriesRelation(
        currentTitle: String,
        currentYear: Int?,
        candidateTitle: String,
        candidateYear: Int?,
    ): String? {
        val cleanCurrent = cleanTitle(currentTitle)
        val cleanCandidate = cleanTitle(candidateTitle)
        if (cleanCurrent.isEmpty() || cleanCandidate.isEmpty()) return null
        if (normalizeKey(cleanCurrent) == normalizeKey(cleanCandidate)) return null

        val stem = extractStem(cleanCurrent) ?: return null
        val normalizedStem = normalizeKey(stem)
        val normalizedCandidate = normalizeKey(cleanCandidate)
        if (!normalizedCandidate.startsWith(normalizedStem)) return null

        val suffix = cleanCandidate.drop(stem.length)
        val validContinuation = if (suffix.isEmpty()) {
            true
        } else if (suffix.startsWith("之") && stem.count(::isCjk) >= 3 && suffix.length >= 3) {
            true
        } else {
            CONTINUATION_HEAD.matches(suffix)
        }
        if (!validContinuation) return null

        return classifyRelationLabel(cleanCurrent, currentYear, cleanCandidate, candidateYear)
    }

    fun seriesRelationPriority(relationLabel: String?): Int = when (relationLabel) {
        "前传", "前作" -> 10
        "续集" -> 9
        "主线" -> 8
        "剧场版" -> 7
        "衍生" -> 6
        "番外" -> 5
        "总集篇" -> 4
        "同系列" -> 3
        else -> 1
    }

    fun extractPrimaryCreators(director: String?, actor: String?, maxTotal: Int = 2): List<String> {
        val result = linkedSetOf<String>()
        fun collectFrom(raw: String?) {
            if (raw.isNullOrBlank() || result.size >= maxTotal) return
            raw.split(*CREATOR_SEPARATORS)
                .map { it.trim() }
                .filter { name ->
                    name.length in 2..16 &&
                        name !in INVALID_CREATORS &&
                        name.lowercase(Locale.ROOT) !in INVALID_CREATORS
                }
                .forEach { name ->
                    if (result.size < maxTotal) result += name
                }
        }
        collectFrom(director)
        collectFrom(actor)
        return result.toList()
    }

    fun extractYearInt(raw: String?): Int? =
        raw?.let { YEAR_REGEX.find(it)?.value?.toIntOrNull() }

    private fun classifyRelationLabel(
        currentTitle: String,
        currentYear: Int?,
        candidateTitle: String,
        candidateYear: Int?,
    ): String {
        when {
            candidateTitle.contains("前传") -> return "前传"
            candidateTitle.contains("剧场版") || candidateTitle.contains("大电影") || candidateTitle.contains("电影版") -> return "剧场版"
            candidateTitle.contains("番外") || candidateTitle.contains("特别篇") -> return "番外"
            candidateTitle.contains("外传") -> return "衍生"
            candidateTitle.contains("总集篇") -> return "总集篇"
        }
        val currentInstallment = extractInstallmentNumber(currentTitle)
        val candidateInstallment = extractInstallmentNumber(candidateTitle)
        if (currentInstallment != null && candidateInstallment != null && currentInstallment != candidateInstallment) {
            return if (candidateInstallment < currentInstallment) "前作" else "续集"
        }
        if (currentInstallment != null && currentInstallment > 1 && candidateInstallment == null &&
            normalizeKey(candidateTitle) == normalizeKey(extractStem(currentTitle).orEmpty())
        ) {
            return "前作"
        }
        if (currentInstallment == null && candidateInstallment != null && candidateInstallment > 1 &&
            normalizeKey(currentTitle) == normalizeKey(extractStem(candidateTitle).orEmpty())
        ) {
            return "续集"
        }
        if (currentYear != null && candidateYear != null && currentYear != candidateYear) {
            return if (candidateYear < currentYear) "前作" else "续集"
        }
        return "同系列"
    }

    private fun extractInstallmentNumber(title: String): Int? {
        SEASON_NUMBER_EXTRACT.find(title)?.let { match ->
            val token = match.groupValues[1].ifBlank { match.groupValues[2] }
            parseChineseOrArabicNumber(token)?.let { return it }
        }
        TRAILING_NUMBER_SUFFIX.matchEntire(title)?.groupValues?.getOrNull(2)?.toIntOrNull()?.let { return it }
        return when {
            title.endsWith("Ⅰ") -> 1
            title.endsWith("Ⅱ") || title.endsWith(" II") -> 2
            title.endsWith("Ⅲ") || title.endsWith(" III") -> 3
            title.endsWith("Ⅳ") || title.endsWith(" IV") -> 4
            title.endsWith("Ⅴ") || title.endsWith(" V") -> 5
            else -> null
        }
    }

    private fun parseChineseOrArabicNumber(token: String): Int? {
        token.toIntOrNull()?.let { return it }
        return when (token) {
            "一" -> 1
            "二", "两" -> 2
            "三" -> 3
            "四" -> 4
            "五" -> 5
            "六" -> 6
            "七" -> 7
            "八" -> 8
            "九" -> 9
            "十" -> 10
            else -> null
        }
    }

    private fun isValidStem(stem: String): Boolean {
        if (stem.isBlank() || stem in GENERIC_STEMS) return false
        if (stem.all(Char::isDigit)) return false
        val cjkCount = stem.count(::isCjk)
        if (cjkCount >= 2) return stem.length <= 14
        val alnumCount = stem.count(Char::isLetterOrDigit)
        return alnumCount >= 4 && stem.length <= 28
    }

    private fun isCjk(ch: Char): Boolean =
        Character.UnicodeScript.of(ch.code) == Character.UnicodeScript.HAN

    private fun normalizeKey(text: String): String =
        text.lowercase(Locale.ROOT).replace(WHITESPACE, "")

    private val WHITESPACE = Regex("""\s+""")
    private val YEAR_REGEX = Regex("""\b(19|20)\d{2}\b""")
    private val SEASON_NUMBER_EXTRACT = Regex(
        """第\s*([一二三四五六七八九十两0-9]+)\s*[季部章篇辑期]|(?:Season|Part|S)\s*([0-9]+)""",
        RegexOption.IGNORE_CASE,
    )
}
