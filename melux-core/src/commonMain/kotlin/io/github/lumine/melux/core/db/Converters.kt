package io.github.lumine.melux.core.db

import androidx.room.TypeConverter

/** Artist credits stay ordered and may contain commas, so they use a control separator. */
internal object Converters {
    private const val SEPARATOR = "\u001F"

    @TypeConverter
    fun artistsToString(artists: List<String>): String = artists.joinToString(SEPARATOR)

    @TypeConverter
    fun stringToArtists(value: String): List<String> =
        if (value.isEmpty()) emptyList() else value.split(SEPARATOR)
}
