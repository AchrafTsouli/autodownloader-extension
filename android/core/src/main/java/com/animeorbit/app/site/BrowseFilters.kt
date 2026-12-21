package com.animeorbit.app.site

/** Filters of the site's /browse (anime) and /movies lists. Values are the site's own. */
data class BrowseFilters(
    val movies: Boolean = false,
    val search: String = "",
    val genres: Set<String> = emptySet(),
    val type: String? = null,
    val status: String? = null,
    val season: String? = null,
    val year: String? = null,
    val source: String? = null,
    val country: String? = null,
    val version: String? = null,
    val sort: String = "A-Z"
) {
    val activeCount get() = genres.size + listOfNotNull(type, status, season, year, source, country, version).size +
        (if (sort != "A-Z") 1 else 0)
}

/** Option lists read from witanime.site/browse on 24 Nov 2026: site value to Arabic label. */
object BrowseOptions {
    val genres = linkedMapOf(
        "action" to "أكشن", "adventure" to "مغامرة", "comedy" to "كوميديا", "drama" to "دراما", "fantasy" to "خيال",
        "romance" to "رومانسي", "sci-fi" to "خيال علمي", "slice-of-life" to "شريحة من الحياة", "supernatural" to "خارق للطبيعة",
        "mystery" to "غموض", "horror" to "رعب", "psychological" to "نفسي", "suspense" to "تشويق", "sports" to "رياضي",
        "school" to "مدرسي", "shounen" to "شونين", "seinen" to "سينين", "shoujo" to "شوجو", "josei" to "جوسيه",
        "isekai" to "إيسكاي", "reincarnation" to "تناسخ", "magic" to "سحر", "super-power" to "قوى خارقة",
        "martial-arts" to "فنون قتالية", "mecha" to "ميكا", "military" to "عسكري", "historical" to "تاريخي",
        "samurai" to "ساموراي", "music" to "موسيقى", "harem" to "حريم", "reverse-harem" to "حريم عكسي", "ecchi" to "إيتشي",
        "gore" to "دموي", "vampire" to "مصاصي الدماء", "zombies" to "زومبي", "post-apocalyptic" to "ما بعد نهاية العالم",
        "time-travel" to "السفر عبر الزمن", "survival" to "بقاء", "detective" to "تحري", "space" to "فضاء",
        "video-game" to "لعبة فيديو", "strategy-game" to "استراتيجي", "mythology" to "أساطير", "parody" to "ساخر",
        "workplace" to "مهني", "gourmet" to "طعام راقي", "medical" to "طبي", "mahou-shoujo" to "فتيات سحرية",
        "cgdct" to "CGDCT", "kids" to "أطفال", "educational" to "تعليمي", "avant-garde" to "الخارج عن المألوف",
        "combat-sports" to "رياضات قتالية", "motorsport" to "رياضة السيارات", "soccer" to "كرة قدم", "basketball" to "كرة السلة",
        "volleyball" to "كرة الطائرة", "baseball" to "بيسبول", "tennis" to "تنس", "badminton" to "كرة الريشة",
        "archery" to "رماية بالقوس", "aviation" to "طيران", "performing-arts" to "فنون الأداء", "visual-arts" to "فنون بصرية",
        "pets" to "حيوانات أليفة", "cats" to "قطط"
    )
    /** The filter value for a genre as an anime page names it ("أكشن", "Action" or "action"), or null. */
    fun genreValue(name: String): String? {
        val text = name.trim()
        val slug = text.lowercase().replace(' ', '-')
        return genres.entries.firstOrNull { (value, label) -> label == text || value == slug }?.key
    }
    val types = listOf("TV", "TV Short", "OVA", "ONA", "Special", "Music")
    val statuses = linkedMapOf("ongoing" to "يعرض الآن", "completed" to "مكتمل", "upcoming" to "قادم")
    val seasons = linkedMapOf("winter" to "شتاء", "spring" to "ربيع", "summer" to "صيف", "fall" to "خريف")
    /** Exactly the years each list offers on the site (24 Nov 2026). */
    val animeYears = ((2026 downTo 1992).map { it.toString() } + listOf("1989", "1986", "1985", "1978"))
    val movieYears = ((2026 downTo 1986).map { it.toString() } + listOf("1984"))
    val sources = listOf("Manga", "Web Manga", "Light Novel", "Novel", "Web Novel", "Visual Novel", "Webtoon", "Game", "Original")
    val countries = linkedMapOf("JP" to "اليابان", "CN" to "الصين", "KR" to "كوريا", "US" to "أمريكا")
    val versions = linkedMapOf("sub" to "مترجم", "dub" to "مدبلج", "both" to "الاثنين")
    val sorts = linkedMapOf("A-Z" to "A → Z", "Z-A" to "Z → A", "Top Rated" to "الأعلى تقييماً", "Most Viewed" to "الأكثر مشاهدة")
}
