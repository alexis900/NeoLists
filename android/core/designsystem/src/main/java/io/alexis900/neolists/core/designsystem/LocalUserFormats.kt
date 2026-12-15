package io.alexis900.neolists.core.designsystem

import androidx.compose.runtime.staticCompositionLocalOf
import io.alexis900.neolists.core.model.DateFormat
import io.alexis900.neolists.core.model.TimeFormat

/** User display preferences shared by the composables. */
data class UserFormats(
    val timeFormat: TimeFormat = TimeFormat.H24,
    val dateFormat: DateFormat = DateFormat.DMY,
    val relativeDates: Boolean = true,
    val dayStartHour: Int = 0
)

val LocalUserFormats = staticCompositionLocalOf { UserFormats() }
