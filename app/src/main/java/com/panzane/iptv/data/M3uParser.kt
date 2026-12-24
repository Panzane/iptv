package com.panzane.iptv.data

import java.io.BufferedReader
import java.io.Reader

/**
 * Streaming parser for extended M3U playlists (#EXTM3U / #EXTINF), as served by IPTV providers.
 *
 * Classification live / movie / series uses, in order:
 *  1. Xtream-Codes style URLs (`/movie/...`, `/series/...`),
 *  2. the `group-title` (keywords such as VOD, Films, Séries...),
 *  3. an SxxExx pattern in the title (series),
 *  4. the file extension (.mp4/.mkv/... => movie, otherwise live).
 */
object M3uParser {

    private val attrRegex = Regex("""([\w-]+)="([^"]*)"""")
    private val episodeRegex = Regex(
        """^(.*?)[\s._\-–|:]*\b[Ss](\d{1,2})[\s._\-]*[EeÉé][Pp]?(\d{1,4})\b.*$"""
    )
    private val altEpisodeRegex = Regex("""^(.*?)[\s._\-–|:]*\b(\d{1,2})x(\d{1,3})\b.*$""")
    private val xtreamLiveRegex = Regex("""^https?://[^/]+/[^/]+/[^/]+/\d+(\.(ts|m3u8))?$""")
    private val vodExtensions = setOf("mp4", "mkv", "avi", "mov", "m4v", "wmv", "flv", "webm", "mpg", "mpeg")

    private val seriesGroupHints = listOf("serie", "série", "series", "séries", "tv show", "tvshow", "saison", "season")
    private val movieGroupHints = listOf("vod", "film", "movie", "cinema", "cinéma", "4k movies")

    fun parse(reader: Reader): List<Entry> {
        val out = ArrayList<Entry>(4096)
        var pendingInfo: String? = null
        var pendingGroup: String? = null
        var userAgent: String? = null
        var referrer: String? = null

        BufferedReader(reader, 64 * 1024).useLines { lines ->
            for (raw in lines) {
                val line = raw.trim().removePrefix("﻿")
                when {
                    line.isEmpty() -> Unit
                    line.startsWith("#EXTINF", ignoreCase = true) -> {
                        pendingInfo = line
                        pendingGroup = null
                        userAgent = null
                        referrer = null
                    }
                    line.startsWith("#EXTGRP:", ignoreCase = true) -> pendingGroup = line.substringAfter(':').trim()
                    line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                        val opt = line.substringAfter(':')
                        when {
                            opt.startsWith("http-user-agent=") -> userAgent = opt.substringAfter('=')
                            opt.startsWith("http-referrer=") || opt.startsWith("http-referer=") ->
                                referrer = opt.substringAfter('=')
                        }
                    }
                    line.startsWith("#") -> Unit
                    else -> {
                        out += buildEntry(out.size, pendingInfo, pendingGroup, line, userAgent, referrer)
                        pendingInfo = null
                        pendingGroup = null
                        userAgent = null
                        referrer = null
                    }
                }
            }
        }
        return out
    }

    private fun buildEntry(
        id: Int, info: String?, extGroup: String?, url: String, ua: String?, ref: String?,
    ): Entry {
        val attrs = HashMap<String, String>()
        var title = url.substringAfterLast('/').substringBeforeLast('.')
        if (info != null) {
            // The title is what follows the first comma *outside* of quoted attribute values.
            val commaIdx = firstCommaOutsideQuotes(info)
            val header = if (commaIdx >= 0) info.substring(0, commaIdx) else info
            if (commaIdx >= 0) title = info.substring(commaIdx + 1).trim()
            attrRegex.findAll(header).forEach { attrs[it.groupValues[1].lowercase()] = it.groupValues[2].trim() }
        }
        if (title.isBlank()) title = attrs["tvg-name"].orEmpty().ifBlank { url }
        val group = attrs["group-title"]?.takeIf { it.isNotBlank() } ?: extGroup ?: "Sans catégorie"
        val logo = attrs["tvg-logo"]?.takeIf { it.isNotBlank() }

        val type = classify(url, group, title)
        var seriesName: String? = null
        var season: Int? = null
        var episode: Int? = null
        if (type == ContentType.SERIES) {
            val m = episodeRegex.matchEntire(title) ?: altEpisodeRegex.matchEntire(title)
            if (m != null) {
                seriesName = m.groupValues[1].trim().trimEnd('-', '|', ':', '.', '_').trim()
                    .ifBlank { null }
                season = m.groupValues[2].toIntOrNull()
                episode = m.groupValues[3].toIntOrNull()
            }
            if (seriesName == null) seriesName = title
        }

        return Entry(
            id = id, name = title, url = url, logo = logo, group = group, type = type,
            tvgId = attrs["tvg-id"]?.takeIf { it.isNotBlank() },
            seriesName = seriesName, season = season, episode = episode,
            userAgent = ua ?: attrs["user-agent"], referrer = ref,
        )
    }

    fun classify(url: String, group: String, title: String): ContentType {
        val path = url.substringBefore('?').lowercase()
        if ("/series/" in path) return ContentType.SERIES
        if ("/movie/" in path || "/movies/" in path) return ContentType.MOVIE
        // Xtream live channel (`/user/pass/123`, `/live/user/pass/123.ts`): live whatever the group says
        // (groups such as "SERIE A" football or "CINE" channels would otherwise look like VOD).
        if ("/live/" in path || xtreamLiveRegex.matches(path)) return ContentType.LIVE

        val g = group.lowercase()
        val looksLikeEpisode = episodeRegex.matches(title) || altEpisodeRegex.matches(title)
        if (seriesGroupHints.any { it in g }) return ContentType.SERIES
        if (looksLikeEpisode && "/live/" !in path) return ContentType.SERIES
        if (movieGroupHints.any { Regex("""\b${Regex.escape(it)}""").containsMatchIn(g) }) return ContentType.MOVIE

        val ext = path.substringAfterLast('/').substringAfterLast('.', "")
        if (ext in vodExtensions) return ContentType.MOVIE
        return ContentType.LIVE
    }

    private fun firstCommaOutsideQuotes(s: String): Int {
        var inQuotes = false
        var first = -1
        for (i in s.indices) {
            when (s[i]) {
                '"' -> inQuotes = !inQuotes
                ',' -> if (!inQuotes) { first = i; break }
            }
        }
        return first
    }
}
