package com.panzane.iptv.data

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** An episode and the day it comes out, in the country of the show. */
data class Airing(val season: Int, val episode: Int, val name: String?, val date: LocalDate)

/** The latest episodes of a show and those to come, as far as TMDB knows, in order. [ended]: there won't be any more. */
data class Schedule(val checkedAt: Long, val ended: Boolean, val episodes: List<Airing>) {

    fun toJson(): String = JSONObject().put("at", checkedAt).put("ended", ended).put("episodes", JSONArray(episodes.map {
        JSONArray(listOf(it.season, it.episode, it.name.orEmpty(), it.date.toString()))
    })).toString()

    companion object {
        /** How long an episode is new. */
        const val RECENT_DAYS = 14L

        /** Null if it can't be read. */
        fun fromJson(json: String): Schedule? = try {
            val root = JSONObject(json)
            val rows = root.getJSONArray("episodes")
            Schedule(root.getLong("at"), root.getBoolean("ended"), (0 until rows.length()).map { rows.getJSONArray(it) }.map {
                Airing(it.getInt(0), it.getInt(1), it.getString(2).ifEmpty { null }, LocalDate.parse(it.getString(3)))
            })
        } catch (e: JSONException) { null } catch (e: java.time.DateTimeException) { null }
    }
}

/** Episodes of a season of [show] that come out on the same day; [inPlaylist] of them can already be watched. */
data class EpisodeRelease(val show: Series, val date: LocalDate, val episodes: List<Airing>, val inPlaylist: Int) {
    /** `S02 E05`, or `S02 E01 à E08` */
    val label: String get() {
        val (first, last) = episodes.first() to episodes.last()
        return "S%02d E%02d".format(first.season, first.episode) + if (last != first) " à E%02d".format(last.episode) else ""
    }

    /** Today's are only out once the provider has them: the hour isn't known. */
    fun isOut(today: LocalDate) = date < today || (date == today && inPlaylist > 0)
}

private fun Series.find(airing: Airing): Entry? = episodes.find { (it.season ?: 1) == airing.season && it.episode == airing.episode }

/** What came out lately and wasn't watched, then what is to come. [copies]: the same show in several languages or qualities. */
fun Schedule.releases(copies: List<Series>, watched: Set<String>, today: LocalDate): List<EpisodeRelease> = episodes
    .filter { it.date >= today.minusDays(Schedule.RECENT_DAYS) }
    .filter { airing -> copies.none { it.find(airing)?.url in watched } }
    .groupBy { it.date to it.season }
    .map { (day, airings) ->
        val show = copies.maxBy { copy -> airings.count { copy.find(it) != null } }
        EpisodeRelease(show, day.first, airings.sortedBy { it.episode }, airings.count { show.find(it) != null })
    }
    .sortedBy { it.date }

private val DAY = DateTimeFormatter.ofPattern("EEEE d MMMM", Locale.FRENCH)
private val DAY_AND_YEAR = DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRENCH)

/** `hier`, `demain`, `jeudi 8 janvier`… */
fun dayName(date: LocalDate, today: LocalDate): String = when (ChronoUnit.DAYS.between(today, date)) {
    -1L -> "hier"
    0L -> "aujourd'hui"
    1L -> "demain"
    else -> (if (ChronoUnit.MONTHS.between(today, date) in -6..6) DAY else DAY_AND_YEAR).format(date)
}

/** What to say on the page of a show: its new episode, then the next one. */
fun Schedule.news(show: Series, watched: Set<String>, today: LocalDate): List<String> {
    val (out, toCome) = releases(listOf(show), watched, today).partition { it.isOut(today) }
    return buildList {
        out.lastOrNull()?.let {
            val several = it.episodes.size > 1
            val released = (if (several) "sortis " else "sorti ") + dayName(it.date, today).let { day -> if (' ' in day) "le $day" else day }
            add(when {
                it.inPlaylist == 0 -> "${it.label} $released, pas encore dans la playlist"
                several -> "Nouveaux épisodes : ${it.label}, $released"
                else -> "Nouvel épisode : ${it.label}, $released"
            })
        }
        val next = toCome.firstOrNull()
        if (next != null) {
            val days = ChronoUnit.DAYS.between(today, next.date)
            add((if (next.episodes.size > 1) "Prochains épisodes : " else "Prochain épisode : ") + next.label + ", " + dayName(next.date, today) +
                if (days in 2..30) " (dans $days jours)" else "")
        } else add(if (ended) "Série terminée" else "Pas de date annoncée pour la suite")
    }
}
