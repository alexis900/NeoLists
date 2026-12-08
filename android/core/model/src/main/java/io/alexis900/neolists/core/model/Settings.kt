package io.alexis900.neolists.core.model

/** First day of the week shown in the calendar. */
enum class WeekStart(val wire: String) {
    MONDAY("monday"),
    SUNDAY("sunday");

    companion object {
        fun fromWire(value: String?): WeekStart =
            entries.firstOrNull { it.wire == value } ?: MONDAY
    }
}

/** View selected when the Tasks screen is first opened. */
enum class DefaultTaskView(val wire: String) {
    TODAY("today"),
    ALL("all"),
    CALENDAR("calendar");

    companion object {
        fun fromWire(value: String?): DefaultTaskView =
            entries.firstOrNull { it.wire == value } ?: ALL
    }
}

enum class TimeFormat(val wire: String) {
    H24("24h"),
    H12("12h");

    companion object {
        fun fromWire(value: String?): TimeFormat =
            entries.firstOrNull { it.wire == value } ?: H24
    }
}

enum class DateFormat(val wire: String) {
    DMY("dmy"),
    MDY("mdy");

    companion object {
        fun fromWire(value: String?): DateFormat =
            entries.firstOrNull { it.wire == value } ?: DMY
    }
}

enum class AppLanguage(val wire: String) {
    SYSTEM("system"),
    SPANISH("es"),
    ENGLISH("en");

    companion object {
        fun fromWire(value: String?): AppLanguage =
            entries.firstOrNull { it.wire == value } ?: SYSTEM
    }
}
