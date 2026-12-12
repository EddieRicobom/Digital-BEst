package app.digitalcompanion.be

import android.content.Context
import android.content.SharedPreferences
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Lê o Health Connect em segundo plano e guarda o resultado do dia.
 * O app consome esse resultado quando volta a abrir. Não escreve nada no
 * Health Connect e não envia dados para a rede.
 */
class AutoSyncWorker(appContext: Context, workerParams: WorkerParameters) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val finishedAt = Instant.now()
        return try {
            if (HealthConnectClient.getSdkStatus(applicationContext) != HealthConnectClient.SDK_AVAILABLE) {
                return finishWithError(prefs, finishedAt, "Health Connect indisponível neste aparelho.")
            }
            val client = HealthConnectClient.getOrCreate(applicationContext)
            val backgroundFeature = client.features.getFeatureStatus(
                HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
            )
            if (backgroundFeature != HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) {
                return finishWithError(prefs, finishedAt, "Atualize o Health Connect para permitir leitura em segundo plano.")
            }
            val granted = client.permissionController.getGrantedPermissions()
            if (!granted.containsAll(requiredPermissions)) {
                return finishWithError(prefs, finishedAt, "Permissão de leitura em segundo plano não concedida.")
            }

            val zone = ZoneId.systemDefault()
            val day = LocalDate.now(zone)
            val start = day.atStartOfDay(zone).toInstant()
            if (!start.isBefore(finishedAt)) return Result.success()

            val steps = preferred(client, StepsRecord.COUNT_TOTAL, start, finishedAt) { it.toDouble() }
            val calories = preferred(client, ActiveCaloriesBurnedRecord.ACTIVE_CALORIES_TOTAL, start, finishedAt) { it.inKilocalories }
            val distance = preferred(client, DistanceRecord.DISTANCE_TOTAL, start, finishedAt) { it.inMeters }
            val workouts = exerciseSummary(client, start, finishedAt)

            if (steps.first == null && calories.first == null && distance.first == null && workouts.minutes == null) {
                return finishWithError(prefs, finishedAt, "Nenhum dado de atividade disponível para hoje.")
            }

            val payload = JSONObject().apply {
                put("day", day.toString())
                put("steps", steps.first ?: JSONObject.NULL)
                put("calories", calories.first ?: JSONObject.NULL)
                put("distanceMeters", distance.first ?: JSONObject.NULL)
                put("exerciseMinutes", workouts.minutes ?: JSONObject.NULL)
                put("exerciseTypes", JSONArray(workouts.types))
                put("sources", JSONObject().apply {
                    put("steps", steps.second ?: JSONObject.NULL)
                    put("calories", calories.second ?: JSONObject.NULL)
                    put("distance", distance.second ?: JSONObject.NULL)
                })
                put("syncedAt", finishedAt.toString())
            }
            prefs.edit()
                .putString(KEY_PENDING, payload.toString())
                .putString(KEY_LAST_RUN, finishedAt.toString())
                .remove(KEY_LAST_ERROR)
                .apply()
            Result.success()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: SecurityException) {
            finishWithError(prefs, finishedAt, "Permissão de saúde revogada; reative a leitura em segundo plano.")
        } catch (e: Exception) {
            finishWithError(prefs, finishedAt, e.message ?: "Falha ao ler o Health Connect em segundo plano.")
        }
    }

    private fun finishWithError(prefs: SharedPreferences, at: Instant, message: String): Result {
        prefs.edit().putString(KEY_LAST_RUN, at.toString()).putString(KEY_LAST_ERROR, message).apply()
        return Result.success()
    }

    private suspend fun <T : Any> preferred(
        client: HealthConnectClient,
        metric: AggregateMetric<T>,
        start: Instant,
        end: Instant,
        value: (T) -> Double?,
    ): Pair<Double?, String?> {
        val selected = readMetric(client, metric, SOURCE_ID, start, end)
        val selectedValue = selected?.let(value)
        if (selectedValue != null) return selectedValue to "selected"
        val combined = readMetric(client, metric, null, start, end)
        val combinedValue = combined?.let(value)
        return combinedValue to if (combinedValue != null) "combined" else null
    }

    private suspend fun <T : Any> readMetric(
        client: HealthConnectClient,
        metric: AggregateMetric<T>,
        sourceId: String?,
        start: Instant,
        end: Instant,
    ): T? {
        val request = AggregateRequest(
            metrics = setOf<AggregateMetric<*>>(metric),
            timeRangeFilter = TimeRangeFilter.between(start, end),
            dataOriginFilter = sourceId?.let { setOf(DataOrigin(packageName = it)) } ?: emptySet(),
        )
        return try {
            client.aggregate(request)[metric]
        } catch (e: SecurityException) {
            null
        }
    }

    private suspend fun exerciseSummary(
        client: HealthConnectClient,
        start: Instant,
        end: Instant,
    ): ExerciseSummary {
        val all = readWorkouts(client, start, end)
        val selected = all.filter { it.metadata.dataOrigin.packageName == SOURCE_ID }
        val sessions = if (selected.isNotEmpty()) selected else all
        val clipped = sessions.mapNotNull { session ->
            val from = maxOf(session.startTime, start)
            val to = minOf(session.endTime, end)
            if (to > from) Triple(from, to, session.exerciseType) else null
        }.sortedBy { it.first }
        if (clipped.isEmpty()) return ExerciseSummary(null, emptyList())

        var totalMillis = 0L
        var currentStart: Instant? = null
        var currentEnd: Instant? = null
        val types = linkedSetOf<String>()
        for ((from, to, type) in clipped) {
            types.add(exerciseLabel(type))
            val activeStart = currentStart
            val activeEnd = currentEnd
            if (activeStart == null || activeEnd == null) {
                currentStart = from
                currentEnd = to
            } else if (from > activeEnd) {
                totalMillis += Duration.between(activeStart, activeEnd).toMillis()
                currentStart = from
                currentEnd = to
            } else if (to > activeEnd) {
                currentEnd = to
            }
        }
        val lastStart = currentStart
        val lastEnd = currentEnd
        if (lastStart != null && lastEnd != null) {
            totalMillis += Duration.between(lastStart, lastEnd).toMillis()
        }
        return ExerciseSummary(if (totalMillis > 0) totalMillis / 60000.0 else null, types.toList())
    }

    private suspend fun readWorkouts(client: HealthConnectClient, start: Instant, end: Instant): List<ExerciseSessionRecord> {
        val records = mutableListOf<ExerciseSessionRecord>()
        return try {
            var token: String? = null
            do {
                val response = client.readRecords(
                    ReadRecordsRequest(
                        recordType = ExerciseSessionRecord::class,
                        timeRangeFilter = TimeRangeFilter.between(start, end),
                        pageSize = 1000,
                        pageToken = token,
                    )
                )
                records += response.records
                token = response.pageToken
            } while (!token.isNullOrEmpty())
            records
        } catch (e: SecurityException) {
            emptyList()
        }
    }

    private fun exerciseLabel(type: Int): String = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "Caminhada"
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "Corrida"
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "Ciclismo"
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER -> "Natação"
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "Trilha"
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING -> "Treino de força"
        ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "Yoga"
        ExerciseSessionRecord.EXERCISE_TYPE_DANCING -> "Dança"
        ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "Elíptico"
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING,
        ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "Remo"
        ExerciseSessionRecord.EXERCISE_TYPE_SOCCER -> "Futebol"
        else -> "Outro exercício"
    }

    private data class ExerciseSummary(val minutes: Double?, val types: List<String>)

    companion object {
        const val PREFS_NAME = "background-health"
        const val KEY_PENDING = "pending"
        const val KEY_LAST_RUN = "last_run"
        const val KEY_LAST_ERROR = "last_error"
        const val UNIQUE_WORK = "health-background-sync"
        const val UNIQUE_NOW = "health-background-sync-now"
        private const val SOURCE_ID = "com.bettermifitness.sync"

        /** Mínimo para o worker funcionar: passos, calorias e leitura em segundo plano. */
        val requiredPermissions: Set<String> = setOf(
            HealthPermission.getReadPermission(StepsRecord::class),
            HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class),
            HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND,
        )

        /** Pedido completo; distância e exercícios são opcionais se o usuário negar. */
        val requestedPermissions: Set<String> = requiredPermissions + setOf(
            HealthPermission.getReadPermission(DistanceRecord::class),
            HealthPermission.getReadPermission(ExerciseSessionRecord::class),
        )
    }
}
