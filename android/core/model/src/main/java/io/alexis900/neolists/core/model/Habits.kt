package io.alexis900.neolists.core.model

import java.time.LocalDate

/** Whether the target is a personal goal or a goal shared by the workspace. */
enum class GoalScope {
    INDIVIDUAL,
    COLLECTIVE;

    companion object {
        fun fromWire(value: String?): GoalScope =
            if (value.equals("collective", ignoreCase = true)) COLLECTIVE else INDIVIDUAL
    }
}

enum class HabitFrequency {
    DAILY,
    WEEKLY,
    MONTHLY,
    CUSTOM;

    companion object {
        fun fromWire(value: String?): HabitFrequency =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: DAILY
    }
}

/** Shared habits belong to the workspace; private ones are only visible to their owner. */
enum class HabitVisibility {
    SHARED,
    PRIVATE;

    companion object {
        fun fromWire(value: String?): HabitVisibility =
            if (value.equals("private", ignoreCase = true)) PRIVATE else SHARED
    }
}

enum class HabitStatus {
    ACTIVE,
    PAUSED,
    ARCHIVED;

    companion object {
        fun fromWire(value: String?): HabitStatus =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: ACTIVE
    }
}

/** A habit is its own entity, scoped to a workspace (the personal one if private). */
data class Habit(
    val id: String,
    val workspaceId: String?,
    val ownerUserId: String,
    val categoryId: String?,
    val name: String,
    val description: String,
    val iconKey: String,
    val colorKey: String,
    val kind: HabitKind,
    val unit: String?,
    val target: Int?,
    val goalScope: GoalScope,
    val frequency: HabitFrequency,
    /** ISO weekdays (1 = Monday) for weekly habits. */
    val daysOfWeek: List<Int>,
    val timesPerPeriod: Int?,
    val intervalDays: Int?,
    val startsOn: LocalDate,
    val endsOn: LocalDate?,
    val status: HabitStatus,
    val visibility: HabitVisibility = HabitVisibility.SHARED,
    val version: Long,
    val serverSeq: Long,
    val updatedAtMillis: Long,
    val localSyncState: LocalSyncState
)

/** Fields a member can set when creating or editing a habit. */
data class HabitDraft(
    val workspaceId: String,
    val name: String,
    val description: String = "",
    val iconKey: String = "habit",
    val colorKey: String = "emerald",
    val kind: HabitKind = HabitKind.BUILD,
    val unit: String? = null,
    val target: Int? = null,
    val goalScope: GoalScope = GoalScope.INDIVIDUAL,
    val frequency: HabitFrequency = HabitFrequency.DAILY,
    val daysOfWeek: List<Int> = emptyList(),
    val timesPerPeriod: Int? = null,
    val intervalDays: Int? = null,
    val startsOn: LocalDate = LocalDate.now(),
    val endsOn: LocalDate? = null,
    val categoryId: String? = null,
    val status: HabitStatus = HabitStatus.ACTIVE,
    val visibility: HabitVisibility = HabitVisibility.SHARED
)

/** A member's own tracking labels; only its owner can rename or delete it. */
data class HabitCategory(
    val id: String,
    val workspaceId: String?,
    val ownerUserId: String,
    val name: String,
    val colorKey: String,
    val updatedAtMillis: Long,
    val localSyncState: LocalSyncState
)

/**
 * One additive progress record. Several records on the same day sum up, and a
 * correction keeps the history. Only [userId] can change or delete it.
 */
data class HabitCompletion(
    val id: String,
    val habitId: String,
    val workspaceId: String?,
    val userId: String,
    val completedOn: LocalDate,
    val timezone: String,
    val amount: Int,
    val note: String?,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val localSyncState: LocalSyncState
)
