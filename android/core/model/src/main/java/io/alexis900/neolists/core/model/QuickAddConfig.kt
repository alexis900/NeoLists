package io.alexis900.neolists.core.model

/** Actions that can be shown in the quick task creation sheet. */
enum class QuickAddAction(val wire: String) {
    SPACE("space"),
    ASSIGNEE("assignee"),
    PRIORITY("priority"),
    DATE("date"),
    REMINDER("reminder"),
    LABELS("labels"),
    DEADLINE("deadline"),
    LOCATION("location"),
    ATTACHMENT("attachment");

    companion object {
        fun fromWire(value: String): QuickAddAction? =
            entries.firstOrNull { it.wire == value }
    }
}

data class QuickAddActionPreference(
    val action: QuickAddAction,
    val enabled: Boolean
)

object QuickAddConfig {
    const val DEFAULT_WIRE =
        "space:1,assignee:0,priority:0,date:1,reminder:0,labels:1,deadline:0,location:0,attachment:0"

    val defaults: List<QuickAddActionPreference> = parse(DEFAULT_WIRE)

    /** Parses `action:0|1` pairs preserving the stored order and appending missing actions. */
    fun parse(raw: String?): List<QuickAddActionPreference> {
        val parsed = linkedMapOf<QuickAddAction, Boolean>()
        raw?.split(',')?.forEach { entry ->
            val key = entry.substringBefore(':', "")
            val flag = entry.substringAfter(':', "")
            if (flag != "0" && flag != "1") return@forEach
            val action = QuickAddAction.fromWire(key.trim()) ?: return@forEach
            if (action !in parsed) parsed[action] = flag == "1"
        }
        return parsed.map { (action, enabled) ->
            QuickAddActionPreference(action, enabled)
        } + QuickAddAction.entries
            .filter { it !in parsed }
            .map { action -> QuickAddActionPreference(action, defaultEnabled(action)) }
    }

    /** Serializes every action once, preserving the order of [preferences]. */
    fun format(preferences: List<QuickAddActionPreference>): String {
        val seen = linkedSetOf<QuickAddAction>()
        val ordered = buildList {
            preferences.forEach { pref ->
                if (seen.add(pref.action)) add(pref)
            }
            QuickAddAction.entries
                .filter { it !in seen }
                .forEach { action -> add(QuickAddActionPreference(action, defaultEnabled(action))) }
        }
        return ordered.joinToString(",") { pref ->
            "${pref.action.wire}:${if (pref.enabled) 1 else 0}"
        }
    }

    fun toggle(
        preferences: List<QuickAddActionPreference>,
        action: QuickAddAction
    ): List<QuickAddActionPreference> = parse(format(preferences)).map { pref ->
        if (pref.action == action) pref.copy(enabled = !pref.enabled) else pref
    }

    fun move(
        preferences: List<QuickAddActionPreference>,
        from: Int,
        to: Int
    ): List<QuickAddActionPreference> {
        val ordered = parse(format(preferences)).toMutableList()
        if (from !in ordered.indices || to !in ordered.indices || from == to) return ordered
        val item = ordered.removeAt(from)
        ordered.add(to, item)
        return ordered
    }

    private fun defaultEnabled(action: QuickAddAction): Boolean = when (action) {
        QuickAddAction.SPACE, QuickAddAction.DATE, QuickAddAction.LABELS -> true
        else -> false
    }
}
