package ai.opencode.feature.session

import ai.opencode.core.sharing.shared
import ai.opencode.core.store.Effect
import ai.opencode.core.store.Reduced
import ai.opencode.core.store.cancellable
import ai.opencode.feature.session.SessionFeature.Action
import ai.opencode.feature.session.SessionFeature.CancelID
import ai.opencode.feature.session.SessionFeature.State
import ai.opencode.server.CachedDraftActivity
import ai.opencode.server.OpenCodeClientError
import ai.opencode.server.ServerSharedKeys
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.ceil
import kotlin.math.sqrt
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive

data class DraftActivity(
    val identity: State.TaskIdentity,
    val at: OffsetDateTime,
    val steps: Map<String, Int>?,
) {
    // The desktop groups the whole range by the current offset, including across DST.
    internal val from: OffsetDateTime get() = at.toLocalDate().minusDays(7L * maxWeeks - 1).atStartOfDay().atOffset(at.offset)

    internal data class Calendar(val start: LocalDate, val levels: List<Int>, val total: Int)

    internal fun calendar(weeks: Int): Calendar {
        val today = at.toLocalDate()
        val start = today.with(DayOfWeek.MONDAY).minusWeeks(weeks - 1L)
        val counts = List((today.toEpochDay() - start.toEpochDay() + 1).toInt()) { index ->
            steps?.get(start.plusDays(index.toLong()).toString()) ?: 0
        }
        val peak = counts.max().coerceAtLeast(1).toDouble()
        return Calendar(start, counts.map { ceil(4 * sqrt(it / peak)).toInt() }, counts.sum())
    }

    internal companion object {
        const val maxWeeks = 52
        const val maxServers = 8
    }
}

internal val State.draftActivityWatch: State.TaskIdentity?
    get() = draftActivityHeader?.takeIf { isVisible && isSceneActive && pollsServer && canChooseProject && it == taskIdentity }

internal fun SessionFeature.reduceDraftActivity(state: State, action: Action): Reduced<State, Action>? = when (action) {
    is Action.DraftActivityVisible -> when {
        action.visible && action.identity == state.taskIdentity -> {
            val id = action.identity
            val cached = shared(ServerSharedKeys.cachedDraftActivity).value[id.serverID]
            val activity = cached?.let {
                DraftActivity(id, it.capturedAt.atOffset(ZoneOffset.ofTotalSeconds(it.offsetSeconds)), it.steps)
            } ?: state.draftActivity?.takeIf { it.identity == id }
            Reduced(state.copy(draftActivityHeader = id, draftActivity = activity))
        }
        !action.visible && action.identity == state.draftActivityHeader -> Reduced(state.copy(draftActivityHeader = null))
        else -> Reduced(state)
    }
    is Action.DraftActivityChanged -> {
        val activity = action.activity
        val steps = activity.steps
        val range = activity.from.toLocalDate().toString()..activity.at.toLocalDate().toString()
        when {
            activity.identity != state.draftActivityWatch -> Reduced(state)
            steps == null && state.draftActivity?.steps != null -> Reduced(state)
            steps == null -> Reduced(state.copy(draftActivity = activity))
            steps.keys.any { it !in range } -> Reduced(state)
            else -> {
                val key = activity.identity.serverID
                val snapshot = CachedDraftActivity(activity.at.toInstant(), activity.at.offset.totalSeconds, steps)
                shared(ServerSharedKeys.cachedDraftActivity).update { saved ->
                    ((saved - key) + (key to snapshot)).toList().takeLast(DraftActivity.maxServers).toMap()
                }
                Reduced(state.copy(draftActivity = activity))
            }
        }
    }
    else -> null
}

internal fun SessionFeature.pollDraftActivity(state: State, identity: State.TaskIdentity): Effect<Action> {
    val server = state.server
    val client = openCodeClient
    val clock = clock
    val date = date
    val cached = state.draftActivity?.takeIf { it.identity == identity && it.steps != null }
    return Effect.run<Action> { send ->
        fun now() = date.now().atZone(ZoneId.systemDefault()).toOffsetDateTime()
        suspend fun waitForRefresh(at: OffsetDateTime) {
            val current = now()
            if (at.offset != current.offset || at.toLocalDate() != current.toLocalDate()) return
            val millis = current.toInstant().toEpochMilli()
            val age = (millis - at.toInstant().toEpochMilli()).milliseconds
            if (age < 0.milliseconds || age >= 5.minutes) return
            val midnight = current.toLocalDate().plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant()
            clock.sleep(minOf(5.minutes - age, (midnight.toEpochMilli() - millis).milliseconds))
        }
        if (cached != null) waitForRefresh(cached.at)
        while (currentCoroutineContext().isActive) {
            val activity = DraftActivity(identity, now(), null)
            val steps = try {
                client.sessionActivity(server, activity.from)
            } catch (_: OpenCodeClientError) {
                null
            }
            send(Action.DraftActivityChanged(activity.copy(steps = steps)))
            waitForRefresh(activity.at)
        }
    }.cancellable(CancelID.DraftActivity, cancelInFlight = true)
}
