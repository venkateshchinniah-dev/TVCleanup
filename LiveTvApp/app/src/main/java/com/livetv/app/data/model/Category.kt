package com.livetv.app.data.model

enum class Category(val displayName: String) {
    ALL("All Channels"),
    NEWS("News"),
    ENTERTAINMENT("Entertainment"),
    DEVOTIONAL("Devotional"),
    MUSIC("Music"),
    KIDS("Kids"),
    SPORTS("Sports"),
    FAVORITES("Favorites");

    companion object {
        fun fromGroupTitle(title: String?, name: String? = null): Category {
            val clean = ((title ?: "") + " " + (name ?: "")).trim().lowercase()
            return when {
                clean.contains("news") || clean.contains("seithigal") || clean.contains("murasu") -> NEWS
                clean.contains("relig") || clean.contains("bakthi") || clean.contains("devot") ||
                        clean.contains("god") || clean.contains("temple") || clean.contains("sivan") ||
                        clean.contains("jesus") || clean.contains("angel tv") || clean.contains("hebron") ||
                        clean.contains("hosanna") || clean.contains("madha") || clean.contains("aastha") ||
                        clean.contains("aaseervatham") || clean.contains("sankara") || clean.contains("svbc") -> DEVOTIONAL
                clean.contains("music") || clean.contains("isai") || clean.contains("song") ||
                        clean.contains("tunes") || clean.contains("7s music") -> MUSIC
                clean.contains("kid") || clean.contains("animat") || clean.contains("pogo") ||
                        clean.contains("cartoon") || clean.contains("chithiram") || clean.contains("sonic") ||
                        clean.contains("nick") || clean.contains("disney junior") -> KIDS
                clean.contains("sport") -> SPORTS
                else -> ENTERTAINMENT
            }
        }
    }
}
