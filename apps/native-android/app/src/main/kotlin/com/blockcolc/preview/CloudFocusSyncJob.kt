package com.blockcolc.preview

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.util.Log

/** The local timer is the outbox. A one-shot job survives an offline phase
 * transition or a process stop and reuses the controller's sync lane. */
class CloudFocusSyncJob : JobService() {
    private var running: JobParameters? = null

    override fun onStartJob(params: JobParameters): Boolean {
        running = params
        active.set(true)
        reenqueueRequested.set(false)
        val controller = NativeCloudController.get(this, PreviewRuntime.get(this))
        controller.flushPendingFocus { retry ->
            if (running === params) {
                running = null
                active.set(false)
                val needsRetry = retry || reenqueueRequested.getAndSet(false)
                jobFinished(params, needsRetry)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        if (running?.jobId == params.jobId) {
            running = null
            active.set(false)
        }
        return true
    }

    companion object {
        private const val ID = 2807
        private val active = java.util.concurrent.atomic.AtomicBoolean(false)
        private val reenqueueRequested = java.util.concurrent.atomic.AtomicBoolean(false)

        internal fun enqueue(context: Context) {
            if (active.get()) reenqueueRequested.set(true)
            val scheduler = context.getSystemService(JobScheduler::class.java)
            try {
                if (scheduler.allPendingJobs.any { it.id == ID }) return
                val job = JobInfo.Builder(ID, ComponentName(context, CloudFocusSyncJob::class.java))
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setMinimumLatency(2_000)
                    .setBackoffCriteria(10_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                    .setPersisted(true)
                    .build()
                if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) {
                    Log.w("BlockcolcCloud", "Focus retry could not be scheduled")
                }
            } catch (error: RuntimeException) {
                Log.w("BlockcolcCloud", "Focus retry could not be scheduled", error)
            }
        }

        internal fun cancel(context: Context) {
            reenqueueRequested.set(false)
            runCatching { context.getSystemService(JobScheduler::class.java).cancel(ID) }
                .onFailure { Log.w("BlockcolcCloud", "Could not clear acknowledged focus retry", it) }
        }
    }
}
