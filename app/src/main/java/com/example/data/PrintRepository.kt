package com.example.data

import android.content.Context
import com.example.model.JobSource
import com.example.model.JobStatus
import com.example.model.JobType
import com.example.model.PrintJob
import com.example.model.PrinterConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID

class PrintRepository(
    private val dao: PrintDao,
    private val prefs: ConfigPreferencesStore,
    private val cloudClient: CloudPrintSyncClient = CloudPrintSyncClient()
) {
    constructor(context: Context) : this(
        dao = PrintDatabase.getInstance(context).printDao(),
        prefs = ConfigPreferencesStore(context)
    )

    fun observePrinterConfig(): Flow<PrinterConfig> = prefs.configFlow

    suspend fun getPrinterConfig(): PrinterConfig = prefs.configFlow.first()

    suspend fun savePrinterConfig(config: PrinterConfig): Result<Unit> = runCatching {
        prefs.saveConfig(config)
    }

    fun observePrintJobs(): Flow<List<PrintJob>> = dao.observeAllJobs().map { list ->
        list.map { it.toDomain() }
    }

    suspend fun enqueuePrintJob(
        title: String,
        content: String,
        jobType: JobType,
        source: JobSource,
        copies: Long = 1L,
        cutPaper: Boolean = true,
        qrPayload: String? = null,
        remoteJobId: String? = null
    ): Result<String> = runCatching {
        val cleanTitle = title.trim().take(120)
        val cleanContent = content.trimEnd().take(16000)
        require(cleanTitle.isNotEmpty()) { "Il titolo della stampa non può essere vuoto." }
        require(cleanContent.isNotEmpty()) { "Il contenuto della stampa non può essere vuoto." }

        if (!remoteJobId.isNullOrBlank() && dao.existsByRemoteId(remoteJobId)) {
            return@runCatching remoteJobId
        }

        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        dao.insertJob(
            PrintJobEntity(
                id = id,
                remoteJobId = remoteJobId,
                printerId = PrinterConfig.DEFAULT_PRINTER_ID,
                title = cleanTitle,
                content = cleanContent,
                jobType = jobType.wire,
                source = source.wire,
                status = JobStatus.PENDING.wire,
                copies = copies.coerceIn(1L, 10L),
                cutPaper = cutPaper,
                qrPayload = qrPayload?.trim()?.take(500)?.takeIf { it.isNotEmpty() },
                errorMessage = null,
                ackSynced = remoteJobId.isNullOrBlank(),
                createdAtMillis = now,
                updatedAtMillis = now,
                printedAtMillis = null
            )
        )
        id
    }

    suspend fun flushPendingAcks(): Result<Int> = runCatching {
        val config = prefs.configFlow.first()
        val pendingAcks = dao.getPendingAckJobs()
        var synced = 0
        for (entity in pendingAcks) {
            val remoteId = entity.remoteJobId ?: continue
            val isPrinted = entity.status == JobStatus.PRINTED.wire
            val ackRes = cloudClient.acknowledgeJob(
                config = config,
                remoteJobId = remoteId,
                printed = isPrinted,
                printedAtMillis = entity.printedAtMillis ?: entity.updatedAtMillis,
                errorMessage = entity.errorMessage
            )
            ackRes.getOrThrow()
            dao.markAckSynced(entity.id)
            synced++
        }
        synced
    }

    suspend fun syncFromCloudEndpoint(): Result<Int> = runCatching {
        flushPendingAcks().getOrThrow()
        val config = prefs.configFlow.first()
        val fetched = cloudClient.fetchPendingJobs(config).getOrThrow()
        var inserted = 0
        for (remote in fetched) {
            if (!dao.existsByRemoteId(remote.remoteJobId)) {
                enqueuePrintJob(
                    title = remote.title,
                    content = remote.content,
                    jobType = remote.jobType,
                    source = JobSource.CLOUD_POLL,
                    copies = remote.copies,
                    cutPaper = remote.cutPaper,
                    qrPayload = remote.qrPayload,
                    remoteJobId = remote.remoteJobId
                ).onSuccess {
                    inserted++
                }
            }
        }
        inserted
    }

    suspend fun claimPrintJob(jobId: String): Result<Unit> = runCatching {
        dao.updateStatus(jobId, JobStatus.PRINTING.wire, System.currentTimeMillis())
    }

    suspend fun markJobPrinted(job: PrintJob): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        val hasRemote = !job.remoteJobId.isNullOrBlank()
        dao.markPrinted(
            id = job.id,
            status = JobStatus.PRINTED.wire,
            printedAt = now,
            updatedAt = now,
            ackSynced = !hasRemote
        )
        if (hasRemote) {
            val config = prefs.configFlow.first()
            val ackRes = cloudClient.acknowledgeJob(
                config = config,
                remoteJobId = job.remoteJobId!!,
                printed = true,
                printedAtMillis = now
            )
            if (ackRes.isSuccess) {
                dao.markAckSynced(job.id)
            }
        }
    }

    suspend fun markJobFailed(job: PrintJob, errorMessage: String): Result<Unit> = runCatching {
        val now = System.currentTimeMillis()
        val hasRemote = !job.remoteJobId.isNullOrBlank()
        dao.markFailed(
            id = job.id,
            status = JobStatus.FAILED.wire,
            errorMessage = errorMessage.take(1000),
            updatedAt = now,
            ackSynced = !hasRemote
        )
        if (hasRemote) {
            val config = prefs.configFlow.first()
            val ackRes = cloudClient.acknowledgeJob(
                config = config,
                remoteJobId = job.remoteJobId!!,
                printed = false,
                errorMessage = errorMessage
            )
            if (ackRes.isSuccess) {
                dao.markAckSynced(job.id)
            }
        }
    }

    suspend fun retryFailedJob(jobId: String): Result<Unit> = runCatching {
        dao.updateStatus(jobId, JobStatus.PENDING.wire, System.currentTimeMillis())
    }

    suspend fun reprintJob(job: PrintJob): Result<String> {
        return enqueuePrintJob(
            title = "${job.title} (Ristampa)".take(120),
            content = job.content,
            jobType = job.resolvedType,
            source = JobSource.POS_LOCAL,
            copies = job.copies,
            cutPaper = job.cutPaper,
            qrPayload = job.qrPayload
        )
    }

    suspend fun deletePrintJob(jobId: String): Result<Unit> = runCatching {
        dao.deleteById(jobId)
    }
}
