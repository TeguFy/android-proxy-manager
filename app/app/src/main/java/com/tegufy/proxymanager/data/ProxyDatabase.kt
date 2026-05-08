package com.tegufy.proxymanager.data

import androidx.room.*
import kotlinx.coroutines.flow.Flow

// ─── Entities ─────────────────────────────────────────────────────────────────

@Entity(tableName = "proxies")
data class ProxyEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val host: String,
    val port: Int,
    val type: ProxyType = ProxyType.HTTP,
    val username: String? = null,
    val password: String? = null,
    val isActive: Boolean = false,
    val lastTestedMs: Long = 0,
    val lastLatencyMs: Int = -1,  // -1 = untested, -2 = failed
    val createdAt: Long = System.currentTimeMillis()
)

enum class ProxyType { HTTP, HTTPS, SOCKS4, SOCKS5 }

@Entity(tableName = "app_proxy_assignments")
data class AppProxyAssignment(
    @PrimaryKey val packageName: String,
    val proxyId: Long,          // FK to ProxyEntity
    val enabled: Boolean = true,
    val appName: String = "",
    val uid: Int = -1
)

// ─── DAOs ─────────────────────────────────────────────────────────────────────

@Dao
interface ProxyDao {
    @Query("SELECT * FROM proxies ORDER BY createdAt DESC")
    fun getAllProxies(): Flow<List<ProxyEntity>>

    @Query("SELECT * FROM proxies WHERE id = :id")
    suspend fun getProxyById(id: Long): ProxyEntity?

    @Query("SELECT * FROM proxies WHERE isActive = 1 LIMIT 1")
    suspend fun getActiveProxy(): ProxyEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertProxy(proxy: ProxyEntity): Long

    @Update
    suspend fun updateProxy(proxy: ProxyEntity)

    @Delete
    suspend fun deleteProxy(proxy: ProxyEntity)

    @Query("UPDATE proxies SET isActive = 0")
    suspend fun clearActiveProxy()

    @Query("UPDATE proxies SET isActive = 1 WHERE id = :id")
    suspend fun setActiveProxy(id: Long)

    @Query("UPDATE proxies SET lastTestedMs = :time, lastLatencyMs = :latency WHERE id = :id")
    suspend fun updateTestResult(id: Long, time: Long, latency: Int)
}

@Dao
interface AppProxyDao {
    @Query("SELECT * FROM app_proxy_assignments")
    fun getAllAssignments(): Flow<List<AppProxyAssignment>>

    @Query("SELECT * FROM app_proxy_assignments WHERE packageName = :pkg")
    suspend fun getAssignment(pkg: String): AppProxyAssignment?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setAssignment(assignment: AppProxyAssignment)

    @Query("DELETE FROM app_proxy_assignments WHERE packageName = :pkg")
    suspend fun removeAssignment(pkg: String)

    @Query("SELECT * FROM app_proxy_assignments WHERE enabled = 1")
    suspend fun getEnabledAssignments(): List<AppProxyAssignment>
}

// ─── Database ─────────────────────────────────────────────────────────────────

@Database(
    entities = [ProxyEntity::class, AppProxyAssignment::class],
    version = 1,
    exportSchema = false
)
@TypeConverters(Converters::class)
abstract class ProxyDatabase : RoomDatabase() {
    abstract fun proxyDao(): ProxyDao
    abstract fun appProxyDao(): AppProxyDao
}

class Converters {
    @TypeConverter
    fun fromProxyType(type: ProxyType): String = type.name

    @TypeConverter
    fun toProxyType(value: String): ProxyType = ProxyType.valueOf(value)
}
