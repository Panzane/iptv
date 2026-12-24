package com.panzane.iptv.cast

/** Best guess of a stream's MIME type from its URL (IPTV servers rarely send a useful one). */
fun guessMimeType(url: String, isLive: Boolean): String {
    val path = url.substringBefore('?').lowercase()
    return when {
        path.endsWith(".m3u8") || "m3u8" in url.lowercase() -> "application/x-mpegURL"
        path.endsWith(".mp4") || path.endsWith(".m4v") -> "video/mp4"
        path.endsWith(".mkv") -> "video/x-matroska"
        path.endsWith(".webm") -> "video/webm"
        path.endsWith(".avi") -> "video/x-msvideo"
        path.endsWith(".mov") -> "video/quicktime"
        path.endsWith(".ts") || isLive -> "video/mp2t"
        else -> "video/mp4"
    }
}
