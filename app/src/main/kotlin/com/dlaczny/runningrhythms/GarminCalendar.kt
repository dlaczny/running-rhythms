package com.dlaczny.runningrhythms

import com.dlaczny.runningrhythms.data.Repository
import com.dlaczny.runningrhythms.domain.Dates
import com.dlaczny.runningrhythms.domain.IsoDate
import com.dlaczny.runningrhythms.domain.Watch
import com.dlaczny.runningrhythms.domain.WatchTodo
import com.dlaczny.runningrhythms.domain.Workout
import com.dlaczny.runningrhythms.garmin.GarminClient
import com.dlaczny.runningrhythms.garmin.GarminNoConnection
import com.dlaczny.runningrhythms.garmin.GarminRateLimited
import com.dlaczny.runningrhythms.garmin.GarminService
import com.dlaczny.runningrhythms.garmin.GarminSignInRequired
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Brings the workouts on the Garmin calendar in line with the plan ([Watch] decides what that takes): deletes the ones
 * no longer in it, sends changed and moved ones again and, when asked to, the coming days. Everything the app does to
 * the Garmin calendar goes through here, one at a time, so two updates never send the same workout twice.
 */
class GarminCalendar(private val repo: Repository, private val client: GarminClient, private val garmin: GarminService) {
    /** [error] is the last failure; what it stopped stays to be done next time. */
    data class Result(val sent: Int = 0, val removed: Int = 0, val error: Exception? = null)

    private val lock = Mutex()

    private suspend fun todo(): WatchTodo? =
        repo.plan()?.let { Watch.todo(it, Dates.today(), repo.watchSettings(), repo.watchQueue()) }
            ?: repo.watchQueue().remove.takeIf { it.isNotEmpty() }?.let { WatchTodo(it, emptyList(), emptyList()) }

    /** Whether the calendar needs an update that can be made now. */
    suspend fun pending(): Boolean = client.signedIn && todo()?.isEmpty == false

    /** Makes every update that is due. With [sendUntil], workouts up to that day are sent even if they never were. */
    suspend fun update(sendUntil: IsoDate? = null): Result {
        if (sendUntil != null) repo.updateWatchQueue { q -> q.copy(sendUntil = maxOf(q.sendUntil ?: sendUntil, sendUntil)) }
        if (!client.signedIn) return Result()
        return lock.withLock {
            var r = Result()
            /** Runs one update to its end even when the work is cancelled, so what was sent is always recorded. False: no use going on. */
            suspend fun step(done: (Result) -> Result, work: suspend () -> Unit): Boolean {
                currentCoroutineContext().ensureActive()
                try {
                    withContext(NonCancellable) { work() }
                    r = done(r)
                } catch (e: Exception) {
                    r = r.copy(error = e)
                    return !(e is GarminNoConnection || e is GarminRateLimited || e is GarminSignInRequired)
                }
                return true
            }
            val todo = todo() ?: return@withLock r
            for (id in todo.orphans) {
                if (!step({ it.copy(removed = it.removed + 1) }) { garmin.remove(id); repo.updateWatchQueue { q -> q.copy(remove = q.remove - id) } }) return@withLock r
            }
            for (w in todo.takeOff) {
                if (!step({ it.copy(removed = it.removed + 1) }) { takeOff(w) }) return@withLock r
            }
            for (w in todo.send) {
                if (!step({ it.copy(sent = it.sent + 1) }) { send(w) }) return@withLock r
            }
            if (r.error == null) repo.updateWatchQueue { it.copy(sendUntil = null) }
            r
        }
    }

    /** Sends one workout now, whether or not it is on the calendar already. */
    suspend fun push(workoutId: String) = lock.withLock { withContext(NonCancellable) { current(workoutId)?.let { send(it) } } }

    /** Takes one workout off the calendar. */
    suspend fun remove(workoutId: String) = lock.withLock { withContext(NonCancellable) { current(workoutId)?.let { takeOff(it) } } }

    private suspend fun current(id: String): Workout? = repo.plan()?.workouts?.firstOrNull { it.id == id }

    private suspend fun send(w: Workout) {
        val link = try {
            garmin.push(w)
        } catch (e: Exception) {
            // The old copy may be deleted already, so it no longer counts as current and is sent again next time.
            w.garmin?.let { repo.setGarminLink(w.id, it.copy(content = "")) }
            throw e
        }
        repo.setGarminLink(w.id, link)
    }

    private suspend fun takeOff(w: Workout) {
        garmin.remove((w.garmin ?: return).workoutId)
        repo.setGarminLink(w.id, null)
    }
}
