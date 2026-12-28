package com.dlaczny.runningrhythms.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

// Each row keeps the columns the app queries by (ids, dates, links) and the whole domain object as
// JSON. The domain model can then grow without a database migration for every new field; the JSON
// is the same format as backups.

/** The plan's own fields: one row, id 0. */
@Entity(tableName = "plan")
data class PlanRow(
    @PrimaryKey val id: Int = 0,
    val createdAt: String,
    /** Profile, paces and sick days, as JSON. */
    val json: String,
)

@Entity(tableName = "plan_week")
data class WeekRow(
    @PrimaryKey val weekIndex: Int,
    val start: String,
    val json: String,
)

@Entity(tableName = "workout", indices = [Index("date"), Index("completedActivityId")])
data class WorkoutRow(
    @PrimaryKey val id: String,
    val date: String,
    val completedActivityId: Long?,
    val json: String,
)

@Entity(tableName = "activity", indices = [Index("date")])
data class ActivityRow(
    @PrimaryKey val id: Long,
    val date: String,
    val json: String,
)

/** Small values: last sync time and the like. */
@Entity(tableName = "setting")
data class SettingRow(@PrimaryKey val key: String, val value: String)

/**
 * Every change to the plan made by someone other than the user typing it in (the AI, an analysis
 * proposal, an import), with the state before it, so it can be undone.
 */
@Entity(tableName = "change_log", indices = [Index("at")])
data class ChangeRow(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** ISO instant. */
    val at: String,
    /** "user", "ai" or "insights". */
    val author: String,
    val summary: String,
    /** The state before the change, packed by [SnapshotCodec]; null when there was none. */
    @ColumnInfo(name = "before_json") val beforeJson: String?,
    val undone: Boolean = false,
)

/** A log entry without the state it keeps, for lists. */
data class ChangeHead(val id: Long, val at: String, val author: String, val summary: String, val undone: Boolean)

@Dao
interface PlanDao {
    @Query("SELECT * FROM plan WHERE id = 0") suspend fun plan(): PlanRow?
    @Query("SELECT * FROM plan WHERE id = 0") fun observePlan(): Flow<PlanRow?>
    @Query("SELECT * FROM plan_week ORDER BY weekIndex") suspend fun weeks(): List<WeekRow>
    @Query("SELECT * FROM plan_week ORDER BY weekIndex") fun observeWeeks(): Flow<List<WeekRow>>
    @Query("SELECT * FROM workout ORDER BY date, rowid") suspend fun workouts(): List<WorkoutRow>
    @Query("SELECT * FROM workout ORDER BY date, rowid") fun observeWorkouts(): Flow<List<WorkoutRow>>
    @Query("SELECT * FROM workout WHERE date >= :from ORDER BY date, rowid LIMIT :limit")
    fun observeUpcoming(from: String, limit: Int): Flow<List<WorkoutRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putPlan(row: PlanRow)
    @Insert suspend fun putWeeks(rows: List<WeekRow>)
    @Insert suspend fun putWorkouts(rows: List<WorkoutRow>)
    @Query("SELECT * FROM workout WHERE id = :id") suspend fun workout(id: String): WorkoutRow?
    @Upsert suspend fun upsertWorkouts(rows: List<WorkoutRow>)
    @Query("DELETE FROM workout WHERE id IN (:ids)") suspend fun deleteWorkouts(ids: List<String>)

    @Query("DELETE FROM plan") suspend fun clearPlan()
    @Query("DELETE FROM plan_week") suspend fun clearWeeks()
    @Query("DELETE FROM workout") suspend fun clearWorkouts()

    /** Replaces the whole plan in one transaction. */
    @Transaction
    suspend fun replacePlan(plan: PlanRow?, weeks: List<WeekRow>, workouts: List<WorkoutRow>) {
        clearPlan()
        clearWeeks()
        clearWorkouts()
        if (plan != null) {
            putPlan(plan)
            putWeeks(weeks)
            putWorkouts(workouts)
        }
    }
}

@Dao
interface ActivityDao {
    @Query("SELECT * FROM activity ORDER BY date DESC, id DESC") suspend fun all(): List<ActivityRow>
    @Query("SELECT * FROM activity ORDER BY date DESC, id DESC") fun observeAll(): Flow<List<ActivityRow>>
    @Upsert suspend fun upsert(rows: List<ActivityRow>)
    @Query("DELETE FROM activity") suspend fun clear()
}

@Dao
interface SettingDao {
    @Query("SELECT value FROM setting WHERE `key` = :key") suspend fun get(key: String): String?
    @Upsert suspend fun put(row: SettingRow)
    @Query("DELETE FROM setting WHERE `key` = :key") suspend fun delete(key: String)
}

@Dao
interface ChangeDao {
    @Insert suspend fun add(row: ChangeRow): Long
    @Query("SELECT * FROM change_log ORDER BY id DESC LIMIT :limit") suspend fun latest(limit: Int): List<ChangeRow>
    @Query("SELECT id, at, author, summary, undone FROM change_log ORDER BY id DESC LIMIT :limit") suspend fun latestHeads(limit: Int): List<ChangeHead>
    @Query("SELECT id, at, author, summary, undone FROM change_log ORDER BY id DESC LIMIT :limit") fun observeLatest(limit: Int): Flow<List<ChangeHead>>
    @Query("SELECT * FROM change_log WHERE id = :id") suspend fun byId(id: Long): ChangeRow?
    @Query("SELECT COUNT(*) FROM change_log WHERE id > :id AND undone = 0") suspend fun countLater(id: Long): Int
    /** Marks entry [id] and every later one up to [last] as undone. */
    @Query("UPDATE change_log SET undone = 1 WHERE id BETWEEN :id AND :last") suspend fun markUndone(id: Long, last: Long)
    @Query("SELECT id FROM change_log WHERE before_json IS NOT NULL AND before_json NOT LIKE 'gz:%'") suspend fun unpacked(): List<Long>
    @Query("UPDATE change_log SET before_json = :json WHERE id = :id") suspend fun setBefore(id: Long, json: String)
    /** Keeps only the newest [keep] entries. */
    @Query("DELETE FROM change_log WHERE id NOT IN (SELECT id FROM change_log ORDER BY id DESC LIMIT :keep)") suspend fun prune(keep: Int): Int
}

@Database(
    entities = [PlanRow::class, WeekRow::class, WorkoutRow::class, ActivityRow::class, SettingRow::class, ChangeRow::class],
    version = 1,
    exportSchema = true,
)
abstract class RrDatabase : RoomDatabase() {
    abstract fun plans(): PlanDao
    abstract fun activities(): ActivityDao
    abstract fun settings(): SettingDao
    abstract fun changes(): ChangeDao

    companion object {
        const val NAME = "running-rhythms.db"

        fun open(context: Context): RrDatabase =
            Room.databaseBuilder(context.applicationContext, RrDatabase::class.java, NAME).build()

        fun inMemory(context: Context): RrDatabase =
            Room.inMemoryDatabaseBuilder(context.applicationContext, RrDatabase::class.java).build()
    }
}
