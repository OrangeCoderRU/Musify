package max.sab.musify.sync

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import com.google.gson.Gson
import dagger.assisted.AssistedInject
import max.sab.musify.data.model.SyncScope
import max.sab.musify.data.repository.SyncRepository
import java.util.concurrent.TimeUnit

@HiltWorker
class SyncWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted params: WorkerParameters,
    private val repository: SyncRepository
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val result = repository.executeSync(
            expectedGeneration = inputData.getInt(GENERATION, -1),
            allowDeletion = inputData.getBoolean(ALLOW_DELETION, false),
            allowMassDeletion = inputData.getBoolean(ALLOW_MASS_DELETION, false),
            scope = inputData.getString(SCOPE)?.let {
                runCatching { Gson().fromJson(it, SyncScope::class.java) }.getOrNull()
            } ?: SyncScope()
        ) { progress, file ->
            setProgress(Data.Builder().putFloat(PROGRESS, progress).putString(CURRENT_FILE, file).build())
        }
        return when {
            result.isSuccess -> Result.success()
            result.exceptionOrNull() is IllegalArgumentException ||
                result.exceptionOrNull() is SecurityException -> Result.failure()
            runAttemptCount >= 3 -> Result.failure()
            else -> Result.retry()
        }
    }

    companion object {
        const val WORK_NAME = "musify_full_sync"
        const val PROGRESS = "progress"
        const val CURRENT_FILE = "current_file"
        private const val GENERATION = "generation"
        private const val ALLOW_DELETION = "allow_deletion"
        private const val ALLOW_MASS_DELETION = "allow_mass_deletion"
        private const val SCOPE = "scope"

        fun enqueue(context: Context, plan: max.sab.musify.data.model.SyncPlan, confirmed: Boolean) {
            val input = Data.Builder()
                .putInt(GENERATION, plan.generation)
                .putBoolean(ALLOW_DELETION, confirmed)
                .putBoolean(ALLOW_MASS_DELETION, confirmed && plan.isMassDeletion)
                .putString(SCOPE, Gson().toJson(plan.scope))
                .build()
            val request = OneTimeWorkRequest.Builder(SyncWorker::class.java)
                .setInputData(input)
                .setConstraints(
                    Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
                )
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, request)
        }
    }
}
