package io.github.jack4b.leelboxpilot.data

import android.content.Context
import androidx.room3.AutoMigration
import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Delete
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Upsert
import androidx.sqlite.driver.AndroidSQLiteDriver
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "profiles", indices = [Index("host", "port", unique = true)])
data class DeviceProfile(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val host: String,
    val port: Int,
    /** Numer seryjny i model z pierwszego połączenia; zmiana oznacza inne urządzenie pod tym adresem. */
    val identity: String? = null,
    val summary: String = "",
    val color: Int = 0,
    val lastConnected: Long = 0,
)

/** TV sparowane z pilotem przez Wi-Fi. */
@Entity(tableName = "wifi_tvs")
data class WifiTv(
    @PrimaryKey val host: String,
    val name: String,
    /** Skrót klucza TV z parowania; inny klucz pod tym adresem oznacza obce urządzenie. */
    val pin: String,
    val lastUsed: Long,
)

@Entity(tableName = "installs")
data class InstallRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val device: String,
    val fileName: String,
    val packageName: String,
    val version: String,
    val verdict: String,
    val success: Boolean,
    val message: String,
    val time: Long,
)

@Entity(tableName = "snapshots", indices = [Index("device")])
data class SnapshotRecord(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val device: String,
    val time: Long,
    val isBase: Boolean,
    val packageCount: Int,
    val json: String,
)

@Entity(tableName = "debloat_sessions", indices = [Index("device")])
data class DebloatSession(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val device: String,
    val time: Long,
    /** Pakiety, które udało się zmienić, po jednym w wierszu. */
    val packages: String,
    val failures: Int,
    val reverted: Boolean = false,
)

@Entity(tableName = "macros")
data class MacroRecord(@PrimaryKey(autoGenerate = true) val id: Long = 0, val json: String, val onDashboard: Boolean = true)

@Entity(tableName = "snippets")
data class Snippet(@PrimaryKey(autoGenerate = true) val id: Long = 0, val label: String, val command: String)

@Entity(tableName = "shell_history")
data class ShellHistory(@PrimaryKey val command: String, val time: Long)

enum class ShortcutType { APP, KEY, SHELL, INTENT }

@Entity(tableName = "shortcuts")
data class RemoteShortcut(@PrimaryKey(autoGenerate = true) val id: Long = 0, val label: String, val type: ShortcutType, val value: String)

@Entity(tableName = "events")
data class EventRecord(@PrimaryKey(autoGenerate = true) val id: Long = 0, val kind: String, val subject: String, val time: Long)

@Dao
interface ProfileDao {
    @Query("SELECT * FROM profiles ORDER BY lastConnected DESC") fun all(): Flow<List<DeviceProfile>>
    @Query("SELECT * FROM profiles WHERE host = :host AND port = :port") suspend fun find(host: String, port: Int): DeviceProfile?
    @Query("SELECT * FROM profiles WHERE lastConnected > 0 ORDER BY lastConnected DESC LIMIT 1") suspend fun last(): DeviceProfile?
    @Upsert suspend fun save(profile: DeviceProfile): Long
    @Delete suspend fun delete(profile: DeviceProfile)
}

@Dao
interface WifiTvDao {
    @Query("SELECT * FROM wifi_tvs ORDER BY lastUsed DESC") fun all(): Flow<List<WifiTv>>
    @Upsert suspend fun save(tv: WifiTv)
    @Delete suspend fun delete(tv: WifiTv)
}

@Dao
interface SnapshotDao {
    @Query("SELECT id, device, time, isBase, packageCount, '' AS json FROM snapshots WHERE device = :device ORDER BY time DESC")
    fun list(device: String): Flow<List<SnapshotRecord>>
    @Query("SELECT * FROM snapshots WHERE device = :device AND isBase = 1 ORDER BY time LIMIT 1") suspend fun base(device: String): SnapshotRecord?
    @Query("SELECT * FROM snapshots WHERE id = :id") suspend fun get(id: Long): SnapshotRecord?
    @Insert suspend fun add(snapshot: SnapshotRecord): Long

    /** Migawki bazowej nie da się usunąć przypadkiem. */
    @Query("DELETE FROM snapshots WHERE id = :id AND isBase = 0") suspend fun delete(id: Long)

    @Query("SELECT * FROM debloat_sessions WHERE device = :device ORDER BY time DESC") fun sessions(device: String): Flow<List<DebloatSession>>
    @Insert suspend fun addSession(session: DebloatSession)
    @Query("UPDATE debloat_sessions SET reverted = 1 WHERE device = :device") suspend fun markReverted(device: String)
}

@Dao
interface ToolsDao {
    @Query("SELECT * FROM macros ORDER BY id") fun macros(): Flow<List<MacroRecord>>
    @Query("SELECT COUNT(*) FROM macros") suspend fun macroCount(): Int
    @Upsert suspend fun saveMacro(macro: MacroRecord): Long
    @Delete suspend fun deleteMacro(macro: MacroRecord)

    @Query("SELECT * FROM snippets ORDER BY label") fun snippets(): Flow<List<Snippet>>
    @Upsert suspend fun saveSnippet(snippet: Snippet)
    @Delete suspend fun deleteSnippet(snippet: Snippet)

    @Query("SELECT * FROM shell_history ORDER BY time DESC LIMIT 100") fun history(): Flow<List<ShellHistory>>
    @Upsert suspend fun addHistory(entry: ShellHistory)
    @Query("DELETE FROM shell_history") suspend fun clearHistory()

    @Query("SELECT * FROM shortcuts ORDER BY id") fun shortcuts(): Flow<List<RemoteShortcut>>
    @Upsert suspend fun saveShortcut(shortcut: RemoteShortcut)
    @Delete suspend fun deleteShortcut(shortcut: RemoteShortcut)

    @Query("SELECT * FROM events ORDER BY time DESC LIMIT 5") fun events(): Flow<List<EventRecord>>
    @Insert suspend fun addEvent(event: EventRecord)
    @Query("DELETE FROM events WHERE id NOT IN (SELECT id FROM events ORDER BY time DESC LIMIT 200)") suspend fun trimEvents()

    @Query("SELECT * FROM installs ORDER BY time DESC LIMIT 100") fun installs(): Flow<List<InstallRecord>>
    @Insert suspend fun addInstall(record: InstallRecord)
}

@Database(
    entities = [
        DeviceProfile::class, InstallRecord::class, SnapshotRecord::class, DebloatSession::class, MacroRecord::class,
        Snippet::class, ShellHistory::class, RemoteShortcut::class, EventRecord::class, WifiTv::class,
    ],
    version = 2,
    autoMigrations = [AutoMigration(1, 2)],
)
abstract class PilotDatabase : RoomDatabase() {
    abstract fun profiles(): ProfileDao
    abstract fun wifiTvs(): WifiTvDao
    abstract fun snapshots(): SnapshotDao
    abstract fun tools(): ToolsDao

    companion object {
        fun open(context: Context): PilotDatabase =
            Room.databaseBuilder(context, PilotDatabase::class.java, "pilot.db").setDriver(AndroidSQLiteDriver()).build()

        fun inMemory(context: Context): PilotDatabase =
            Room.inMemoryDatabaseBuilder(context, PilotDatabase::class.java).setDriver(AndroidSQLiteDriver()).build()
    }
}
