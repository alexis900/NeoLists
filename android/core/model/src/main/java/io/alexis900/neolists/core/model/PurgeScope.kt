package io.alexis900.neolists.core.model

/** Bulk data that an owner or admin can wipe from a workspace. */
enum class PurgeScope(val wire: String) {
    TASKS("tasks"),
    HABITS("habits"),
    LISTS("lists")
}
