package com.example.data

import android.content.Context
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
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.model.PrintJob
import kotlinx.coroutines.flow.Flow

@Entity(
    tableName = "print_jobs",
    indices = [Index(value = ["remoteJobId"], unique = true)]
)
data class PrintJobEntity(
    @PrimaryKey val id: String,
    val remoteJobId: String?,
    val printerId: String,
    val title: String,
    val content: String,
    val jobType: String,
    val source: String,
    val status: String,
    val copies: Long,
    val cutPaper: Boolean,
    val qrPayload: String?,
    val errorMessage: String?,
    val ackSynced: Boolean = true,
    val createdAtMillis: Long,
    val updatedAtMillis: Long,
    val printedAtMillis: Long?
) {
    fun toDomain(): PrintJob = PrintJob(
        id = id,
        remoteJobId = remoteJobId,
        printerId = printerId,
        title = title,
        content = content,
        jobType = jobType,
        source = source,
        status = status,
        copies = copies,
        cutPaper = cutPaper,
        qrPayload = qrPayload,
        errorMessage = errorMessage,
        ackSynced = ackSynced,
        createdAtMillis = createdAtMillis,
        updatedAtMillis = updatedAtMillis,
        printedAtMillis = printedAtMillis
    )
}

@Dao
interface PrintDao {
    @Query("SELECT * FROM print_jobs ORDER BY createdAtMillis DESC LIMIT 150")
    fun observeAllJobs(): Flow<List<PrintJobEntity>>

    @Query("SELECT EXISTS(SELECT 1 FROM print_jobs WHERE remoteJobId = :remoteId)")
    suspend fun existsByRemoteId(remoteId: String): Boolean

    @Query(
        "SELECT * FROM print_jobs WHERE remoteJobId IS NOT NULL AND ackSynced = 0 " +
            "AND status IN ('printed', 'failed') ORDER BY updatedAtMillis ASC"
    )
    suspend fun getPendingAckJobs(): List<PrintJobEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertJob(job: PrintJobEntity)

    @Query("UPDATE print_jobs SET status = :status, updatedAtMillis = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: String, status: String, updatedAt: Long)

    @Query(
        "UPDATE print_jobs SET status = :status, printedAtMillis = :printedAt, " +
            "updatedAtMillis = :updatedAt, errorMessage = NULL, ackSynced = :ackSynced WHERE id = :id"
    )
    suspend fun markPrinted(
        id: String,
        status: String,
        printedAt: Long,
        updatedAt: Long,
        ackSynced: Boolean
    )

    @Query(
        "UPDATE print_jobs SET status = :status, errorMessage = :errorMessage, " +
            "updatedAtMillis = :updatedAt, ackSynced = :ackSynced WHERE id = :id"
    )
    suspend fun markFailed(
        id: String,
        status: String,
        errorMessage: String,
        updatedAt: Long,
        ackSynced: Boolean
    )

    @Query("UPDATE print_jobs SET ackSynced = 1 WHERE id = :id")
    suspend fun markAckSynced(id: String)

    @Query("DELETE FROM print_jobs WHERE id = :id")
    suspend fun deleteById(id: String)
}

@Database(entities = [PrintJobEntity::class], version = 2, exportSchema = false)
abstract class PrintDatabase : RoomDatabase() {
    abstract fun printDao(): PrintDao

    companion object {
        @Volatile
        private var instance: PrintDatabase? = null

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE print_jobs ADD COLUMN ackSynced INTEGER NOT NULL DEFAULT 1")
            }
        }

        fun getInstance(context: Context): PrintDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    PrintDatabase::class.java,
                    "citaq_print_db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
