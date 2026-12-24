package com.panzane.iptv

import com.panzane.iptv.data.Library
import com.panzane.iptv.data.M3uParser
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/** Manual check against a real playlist: M3U_FILE=/path/playlist.m3u ./gradlew testDebugUnitTest */
class RealPlaylistStats {
    @Test fun stats() {
        val path = System.getenv("M3U_FILE")
        assumeTrue(path != null)
        val t0 = System.nanoTime()
        val entries = File(path!!).reader().use { M3uParser.parse(it) }
        val t1 = System.nanoTime()
        val lib = Library(entries)
        val t2 = System.nanoTime()
        val out = StringBuilder()
        out.appendLine("parse ${(t1 - t0) / 1_000_000} ms, library ${(t2 - t1) / 1_000_000} ms")
        out.appendLine("entries=${entries.size} live=${lib.live.size} movies=${lib.movies.size} " +
            "episodes=${entries.count { it.type.name == "SERIES" }} series=${lib.series.size}")
        out.appendLine("groups live=${lib.liveGroups.size} movies=${lib.movieGroups.size} series=${lib.seriesGroups.size}")
        out.appendLine("--- live groups: " + lib.liveGroups.take(40))
        out.appendLine("--- movie groups: " + lib.movieGroups.take(40))
        out.appendLine("--- series groups: " + lib.seriesGroups.take(40))
        out.appendLine("--- url path prefixes per type:")
        entries.groupBy { it.type to it.url.substringAfter("//").split('/').getOrNull(1) }
            .forEach { (k, v) -> out.appendLine("  $k -> ${v.size}") }
        out.appendLine("--- episodes without season/episode: " +
            entries.count { it.type.name == "SERIES" && it.episode == null })
        entries.filter { it.type.name == "SERIES" && it.episode == null }.take(10).forEach { out.appendLine("  ? ${it.name}") }
        out.appendLine("--- sample series: ")
        lib.series.shuffled(java.util.Random(1)).take(12).forEach {
            out.appendLine("  ${it.name} | seasons=${it.seasons.keys} eps=${it.episodes.size} | ex: ${it.episodes.first().name}")
        }
        out.appendLine("--- series with 1 episode: ${lib.series.count { it.episodes.size == 1 }}")
        out.appendLine("--- live samples: " + lib.live.shuffled(java.util.Random(2)).take(8).map { it.name + " <" + it.url.substringAfterLast('/') + ">" })
        out.appendLine("--- movie samples: " + lib.movies.shuffled(java.util.Random(3)).take(8).map { it.name })
        out.appendLine("--- extensions: " + entries.groupingBy { it.type.name + ":" + it.url.substringAfterLast('.', "none").take(5) }.eachCount())
        File(System.getenv("STATS_OUT") ?: "/dev/null").writeText(out.toString())
    }
}
