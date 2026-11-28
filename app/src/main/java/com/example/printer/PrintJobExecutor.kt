package com.example.printer

import android.content.Context
import com.example.data.PrintRepository
import com.example.model.PrintExecutionResult
import com.example.model.PrintJob
import com.example.model.PrinterConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.Collections

object PrintJobExecutor {

    private val inFlightJobIds = Collections.synchronizedSet(mutableSetOf<String>())
    private val printMutex = Mutex()

    private val _lastExecution = MutableStateFlow<PrintExecutionResult?>(null)
    val lastExecution: StateFlow<PrintExecutionResult?> = _lastExecution.asStateFlow()

    suspend fun processPendingJob(
        context: Context,
        repository: PrintRepository,
        config: PrinterConfig,
        job: PrintJob
    ): PrintExecutionResult? {
        if (job.id.isBlank() || !inFlightJobIds.add(job.id)) {
            return null
        }
        return try {
            printMutex.withLock {
                val claim = repository.claimPrintJob(job.id)
                if (claim.isFailure) return@withLock null

                val result = CitaqPrinterDriver.printJob(context, config, job)
                _lastExecution.value = result
                if (result.success) {
                    repository.markJobPrinted(job)
                } else {
                    repository.markJobFailed(job, result.message)
                }
                result
            }
        } finally {
            inFlightJobIds.remove(job.id)
        }
    }
}
