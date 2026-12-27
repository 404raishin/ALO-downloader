package com.alo.downloader.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.alo.downloader.core.model.DownloadStatus
import com.alo.downloader.core.model.FailureReason
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(task: DownloadTaskEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(tasks: List<DownloadTaskEntity>)

    @Update
    suspend fun update(task: DownloadTaskEntity)

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun get(id: String): DownloadTaskEntity?

    @Transaction
    @Query("SELECT * FROM tasks ORDER BY createdAt DESC")
    fun observeAllWithFiles(): Flow<List<TaskWithFiles>>

    @Transaction
    @Query("SELECT * FROM tasks WHERE status NOT IN ('COMPLETED') ORDER BY createdAt DESC")
    fun observeUnfinished(): Flow<List<TaskWithFiles>>

    @Transaction
    @Query("SELECT * FROM tasks WHERE status = 'COMPLETED' ORDER BY finishedAt DESC")
    fun observeCompleted(): Flow<List<TaskWithFiles>>

    @Query("SELECT * FROM tasks WHERE status IN (:statuses)")
    suspend fun withStatus(statuses: List<DownloadStatus>): List<DownloadTaskEntity>

    @Query("SELECT COUNT(*) FROM tasks WHERE status IN ('QUEUED','PREPARING','RUNNING')")
    suspend fun pendingCount(): Int

    @Query("SELECT COUNT(*) FROM tasks WHERE status IN ('PREPARING','RUNNING')")
    suspend fun runningCount(): Int

    @Query("SELECT * FROM tasks WHERE status = 'FAILED' ORDER BY finishedAt DESC LIMIT :limit")
    suspend fun recentFailed(limit: Int): List<DownloadTaskEntity>

    @Query("SELECT status, COUNT(*) AS count FROM tasks GROUP BY status")
    suspend fun statusCounts(): List<StatusCount>

    @Query("UPDATE tasks SET status = :status WHERE id = :id")
    suspend fun setStatus(id: String, status: DownloadStatus)

    @Query(
        "UPDATE tasks SET progress = :progress, speed = :speed, etaSeconds = :eta, filesDone = :filesDone, " +
            "title = COALESCE(:title, title) WHERE id = :id",
    )
    suspend fun setProgress(id: String, progress: Float, speed: String?, eta: Long?, filesDone: Int, title: String?)

    @Query("UPDATE tasks SET status = 'FAILED', errorReason = :reason, errorMessage = :message, finishedAt = :at WHERE id = :id")
    suspend fun setFailed(id: String, reason: FailureReason, message: String, at: Long)

    /** Back to the queue, to start as soon as there is room; a start time it had is over. */
    @Query(
        "UPDATE tasks SET status = 'QUEUED', scheduledAt = NULL, errorReason = NULL, errorMessage = NULL, errorLog = NULL, progress = -1, " +
            "speed = NULL, etaSeconds = NULL, finishedAt = NULL WHERE id = :id",
    )
    suspend fun requeue(id: String)

    /** Back to waiting for its start time. */
    @Query("UPDATE tasks SET status = 'SCHEDULED', errorReason = NULL, errorMessage = NULL, errorLog = NULL, finishedAt = NULL WHERE id = :id")
    suspend fun reschedule(id: String)

    /** Only from SCHEDULED: the task may have been paused or held since the queue was read. */
    @Query("UPDATE tasks SET status = 'QUEUED' WHERE id = :id AND status = 'SCHEDULED'")
    suspend fun startDue(id: String)

    @Query("UPDATE tasks SET optionsJson = :optionsJson WHERE id = :id")
    suspend fun setOptions(id: String, optionsJson: String)

    /** Tasks left RUNNING by a killed process go back to the queue on next start. */
    @Query("UPDATE tasks SET status = 'QUEUED' WHERE status IN ('PREPARING','RUNNING')")
    suspend fun resetInterrupted(): Int

    /** Holds a platform's waiting tasks; [reason] marks them as held by ALO, not paused by the user. */
    @Query("UPDATE tasks SET status = 'PAUSED', errorReason = :reason WHERE platform = :platform AND status IN ('QUEUED','SCHEDULED')")
    suspend fun holdQueued(platform: String, reason: FailureReason): Int

    /** What a new login for [platform] can help: tasks held by ALO, and those that failed over the login since [since]. */
    @Query(
        "SELECT * FROM tasks WHERE platform = :platform AND ((status = 'PAUSED' AND errorReason IS NOT NULL) OR " +
            "(status = 'FAILED' AND errorReason IN ('LOGIN_REQUIRED','COOKIE_EXPIRED') AND finishedAt >= :since))",
    )
    suspend fun waitingForLogin(platform: String, since: Long): List<DownloadTaskEntity>

    @Query("SELECT id FROM tasks")
    suspend fun allIds(): List<String>

    @Query("DELETE FROM tasks WHERE id = :id")
    suspend fun delete(id: String)

    @Query("DELETE FROM tasks WHERE status IN ('COMPLETED','FAILED','CANCELED')")
    suspend fun clearFinished()
}

@Dao
interface FileDao {
    @Insert
    suspend fun insertAll(files: List<DownloadedFileEntity>)

    @Query("SELECT * FROM files WHERE id = :id")
    suspend fun get(id: Long): DownloadedFileEntity?

    @Query("SELECT * FROM files WHERE taskId = :taskId")
    suspend fun forTask(taskId: String): List<DownloadedFileEntity>

    @Query("DELETE FROM files WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface TemplateDao {
    @Query("SELECT * FROM command_templates ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<CommandTemplateEntity>>

    @Query("SELECT * FROM command_templates WHERE id = :id")
    suspend fun get(id: Long): CommandTemplateEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(template: CommandTemplateEntity): Long

    @Query("DELETE FROM command_templates WHERE id = :id")
    suspend fun delete(id: Long)
}
