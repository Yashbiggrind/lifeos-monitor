package com.lifeos.monitor.data

import android.content.Context
import androidx.room.*
import kotlinx.coroutines.flow.Flow

// All timestamps are UTC epoch millis. "day" strings (yyyy-MM-dd) are derived in the device's current time zone.
@Entity(tableName = "app_interval", primaryKeys = ["pkg", "startMs"])
data class AppInterval(val pkg: String, val startMs: Long, val endMs: Long)

@Entity(tableName = "screen_interval", primaryKeys = ["kind", "startMs"])
data class ScreenInterval(val kind: String, val startMs: Long, val endMs: Long)

@Entity(tableName = "app_meta")
data class AppMeta(@PrimaryKey val pkg: String, val name: String, val isSystem: Boolean,
                   val excluded: Boolean = false, val category: String? = null)

@Entity(tableName = "app_day", primaryKeys = ["day", "pkg"])
data class AppDay(val day: String, val pkg: String, val name: String, val eventMs: Long, val systemMs: Long?,
                  val launches: Int, val firstMs: Long?, val lastMs: Long?, val category: String?,
                  val version: Long, val dirty: Boolean)

@Entity(tableName = "hour_row", primaryKeys = ["day", "hour"])
data class HourRow(val day: String, val hour: Int, val fgMs: Long, val screenMs: Long?, val version: Long, val dirty: Boolean)

@Entity(tableName = "screen_day")
data class ScreenDay(@PrimaryKey val day: String, val fgMs: Long, val interactiveMs: Long?, val nonInteractiveMs: Long?,
                     val lockedMs: Long?, val systemFgMs: Long?, val version: Long, val dirty: Boolean)

@Dao
interface UsageDao {
    // intervals
    @Query("DELETE FROM app_interval WHERE startMs >= :from") suspend fun delAppFrom(from: Long)
    @Query("DELETE FROM screen_interval WHERE startMs >= :from") suspend fun delScreenFrom(from: Long)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putApp(l: List<AppInterval>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putScreen(l: List<ScreenInterval>)
    @Query("SELECT * FROM app_interval WHERE pkg=:p AND startMs<:t ORDER BY startMs DESC LIMIT 1") suspend fun latestApp(p: String, t: Long): AppInterval?
    @Query("SELECT * FROM screen_interval WHERE kind=:k AND startMs<:t ORDER BY startMs DESC LIMIT 1") suspend fun latestScreen(k: String, t: Long): ScreenInterval?
    @Query("SELECT * FROM app_interval WHERE startMs<:to AND endMs>:from") suspend fun appBetween(from: Long, to: Long): List<AppInterval>
    @Query("SELECT * FROM screen_interval WHERE startMs<:to AND endMs>:from") suspend fun screenBetween(from: Long, to: Long): List<ScreenInterval>
    @Query("SELECT MIN(s) FROM (SELECT MIN(startMs) s FROM app_interval WHERE endMs>=:t UNION ALL SELECT MIN(startMs) FROM screen_interval WHERE endMs>=:t)")
    suspend fun provisionalStart(t: Long): Long?
    // meta
    @Query("SELECT * FROM app_meta") suspend fun metas(): List<AppMeta>
    @Query("SELECT * FROM app_meta ORDER BY name") fun metasFlow(): Flow<List<AppMeta>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertMeta(m: AppMeta)
    @Query("UPDATE app_meta SET excluded=:e WHERE pkg=:p") suspend fun setExcluded(p: String, e: Boolean)
    @Query("UPDATE app_meta SET category=:c WHERE pkg=:p") suspend fun setMetaCategory(p: String, c: String?)
    // daily app rows
    @Query("SELECT * FROM app_day WHERE day=:d") suspend fun appDays(d: String): List<AppDay>
    @Query("SELECT * FROM app_day WHERE day=:d") fun appDaysFlow(d: String): Flow<List<AppDay>>
    @Query("SELECT * FROM app_day ORDER BY day, pkg") suspend fun allAppDays(): List<AppDay>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putAppDays(l: List<AppDay>)
    @Query("DELETE FROM app_day WHERE day=:d AND pkg=:p") suspend fun delAppDay(d: String, p: String)
    @Query("DELETE FROM app_day WHERE pkg=:p") suspend fun delAppDaysOf(p: String)
    @Query("DELETE FROM app_interval WHERE pkg=:p") suspend fun delIntervalsOf(p: String)
    @Query("UPDATE app_day SET category=:c, version=:v, dirty=1 WHERE pkg=:p") suspend fun recategorize(p: String, c: String?, v: Long)
    @Query("SELECT * FROM app_day WHERE dirty=1 LIMIT :n") suspend fun dirtyApps(n: Int): List<AppDay>
    @Query("UPDATE app_day SET dirty=0 WHERE day=:d AND pkg=:p AND version=:v") suspend fun appSynced(d: String, p: String, v: Long)
    // hourly
    @Query("SELECT * FROM hour_row WHERE day=:d") suspend fun hoursOf(d: String): List<HourRow>
    @Query("SELECT * FROM hour_row WHERE day=:d ORDER BY hour") fun hoursFlow(d: String): Flow<List<HourRow>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putHours(l: List<HourRow>)
    @Query("SELECT * FROM hour_row WHERE dirty=1 LIMIT :n") suspend fun dirtyHours(n: Int): List<HourRow>
    @Query("UPDATE hour_row SET dirty=0 WHERE day=:d AND hour=:h AND version=:v") suspend fun hourSynced(d: String, h: Int, v: Long)
    // screen day
    @Query("SELECT * FROM screen_day WHERE day=:d") suspend fun screenDay(d: String): ScreenDay?
    @Query("SELECT * FROM screen_day WHERE day=:d") fun screenDayFlow(d: String): Flow<ScreenDay?>
    @Query("SELECT * FROM screen_day WHERE day BETWEEN :a AND :b ORDER BY day") fun screenRange(a: String, b: String): Flow<List<ScreenDay>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putScreenDay(s: ScreenDay)
    @Query("SELECT * FROM screen_day WHERE dirty=1 LIMIT :n") suspend fun dirtyScreen(n: Int): List<ScreenDay>
    @Query("UPDATE screen_day SET dirty=0 WHERE day=:d AND version=:v") suspend fun screenSynced(d: String, v: Long)
    // sync bookkeeping
    @Query("SELECT (SELECT COUNT(*) FROM app_day WHERE dirty=1)+(SELECT COUNT(*) FROM hour_row WHERE dirty=1)+(SELECT COUNT(*) FROM screen_day WHERE dirty=1)")
    fun pendingFlow(): Flow<Int>
    @Query("SELECT (SELECT COUNT(*) FROM app_day WHERE dirty=1)+(SELECT COUNT(*) FROM hour_row WHERE dirty=1)+(SELECT COUNT(*) FROM screen_day WHERE dirty=1)")
    suspend fun pending(): Int
    @Query("UPDATE app_day SET dirty=1") suspend fun dirtyAllApps()
    @Query("UPDATE hour_row SET dirty=1") suspend fun dirtyAllHours()
    @Query("UPDATE screen_day SET dirty=1") suspend fun dirtyAllScreens()
}

@Database(entities = [AppInterval::class, ScreenInterval::class, AppMeta::class, AppDay::class, HourRow::class, ScreenDay::class],
    version = 1, exportSchema = false)
abstract class Db : RoomDatabase() {
   abstract fun dao(): UsageDao
    companion object {
        @Volatile private var inst: Db? = null
        fun get(c: Context): Db = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "lifeos_monitor.db").build().also { inst = it }
        }
    }
}
