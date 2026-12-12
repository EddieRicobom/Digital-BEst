package app.digitalcompanion.be

import androidx.activity.result.ActivityResult
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.PermissionController
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.ActivityCallback
import com.getcapacitor.annotation.CapacitorPlugin
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

@CapacitorPlugin(name = "BackgroundHealth")
class BackgroundHealthPlugin : Plugin() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val permissionContract = PermissionController.createRequestPermissionResultContract()

    override fun handleOnDestroy() {
        scope.cancel()
        super.handleOnDestroy()
    }

    @PluginMethod
    fun status(call: PluginCall) {
        scope.launch {
            try {
                call.resolve(statusPayload())
            } catch (e: Exception) {
                call.reject(e.message ?: "Não foi possível consultar a sincronização em segundo plano.", null, e)
            }
        }
    }

    @PluginMethod
    fun enable(call: PluginCall) {
        scope.launch {
            try {
                val client = clientOrNull()
                if (client == null) {
                    call.reject("Health Connect indisponível neste aparelho.", "unavailable")
                    return@launch
                }
                val backgroundFeature = client.features.getFeatureStatus(
                    HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
                )
                if (backgroundFeature != HealthConnectFeatures.FEATURE_STATUS_AVAILABLE) {
                    call.reject("Atualize o Health Connect para permitir leitura em segundo plano.", "unsupported")
                    return@launch
                }
                val granted = client.permissionController.getGrantedPermissions()
                if (granted.containsAll(AutoSyncWorker.requiredPermissions)) {
                    schedule()
                    call.resolve(statusPayload())
                    return@launch
                }
                val intent = permissionContract.createIntent(context, AutoSyncWorker.requestedPermissions)
                startActivityForResult(call, intent, "permissionResult")
            } catch (e: Exception) {
                call.reject(e.message ?: "Não foi possível ativar a leitura em segundo plano.", null, e)
            }
        }
    }

    @ActivityCallback
    private fun permissionResult(call: PluginCall?, result: ActivityResult) {
        if (call == null) return
        scope.launch {
            try {
                val client = clientOrNull()
                val granted = client?.permissionController?.getGrantedPermissions()
                    ?.containsAll(AutoSyncWorker.requiredPermissions) == true
                if (!granted) {
                    call.reject("Permissão de leitura em segundo plano não concedida.", "permission-denied")
                    return@launch
                }
                schedule()
                call.resolve(statusPayload())
            } catch (e: Exception) {
                call.reject(e.message ?: "Não foi possível ativar a leitura em segundo plano.", null, e)
            }
        }
    }

    @PluginMethod
    fun disable(call: PluginCall) {
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    WorkManager.getInstance(context).cancelUniqueWork(AutoSyncWorker.UNIQUE_WORK)
                    WorkManager.getInstance(context).cancelUniqueWork(AutoSyncWorker.UNIQUE_NOW)
                }
                context.getSharedPreferences(AutoSyncWorker.PREFS_NAME, android.content.Context.MODE_PRIVATE)
                    .edit().remove(AutoSyncWorker.KEY_LAST_ERROR).apply()
                call.resolve(statusPayload())
            } catch (e: Exception) {
                call.reject(e.message ?: "Não foi possível desativar a leitura em segundo plano.", null, e)
            }
        }
    }

    @PluginMethod
    fun consume(call: PluginCall) {
        scope.launch {
            try {
                val prefs = context.getSharedPreferences(AutoSyncWorker.PREFS_NAME, android.content.Context.MODE_PRIVATE)
                val raw = prefs.getString(AutoSyncWorker.KEY_PENDING, null)
                if (raw == null) {
                    call.resolve(JSObject().apply { put("data", JSONObject.NULL) })
                    return@launch
                }
                val data = runCatching { JSONObject(raw) }.getOrNull()
                prefs.edit().remove(AutoSyncWorker.KEY_PENDING).apply()
                call.resolve(JSObject().apply { put("data", data ?: JSONObject.NULL) })
            } catch (e: Exception) {
                call.reject(e.message ?: "Não foi possível ler o resultado em segundo plano.", null, e)
            }
        }
    }

    private fun schedule() {
        val manager = WorkManager.getInstance(context)
        manager.enqueueUniquePeriodicWork(
            AutoSyncWorker.UNIQUE_WORK,
            ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<AutoSyncWorker>(3, TimeUnit.HOURS).build(),
        )
        manager.enqueueUniqueWork(
            AutoSyncWorker.UNIQUE_NOW,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<AutoSyncWorker>().build(),
        )
    }

    private fun clientOrNull(): HealthConnectClient? {
        if (HealthConnectClient.getSdkStatus(context) != HealthConnectClient.SDK_AVAILABLE) return null
        return HealthConnectClient.getOrCreate(context)
    }

    private suspend fun statusPayload(): JSObject {
        val client = clientOrNull()
        val supported = client?.features?.getFeatureStatus(
            HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND
        ) == HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
        val permissionGranted = client?.let {
            runCatching { it.permissionController.getGrantedPermissions().containsAll(AutoSyncWorker.requiredPermissions) }
                .getOrDefault(false)
        } ?: false
        val infos = withContext(Dispatchers.IO) {
            runCatching {
                WorkManager.getInstance(context).getWorkInfosForUniqueWork(AutoSyncWorker.UNIQUE_WORK).get()
            }.getOrDefault(emptyList<androidx.work.WorkInfo>())
        }
        val prefs = context.getSharedPreferences(AutoSyncWorker.PREFS_NAME, android.content.Context.MODE_PRIVATE)
        val payload = JSObject()
        payload.put("supported", supported)
        payload.put("scheduled", infos.any { !it.state.isFinished })
        payload.put("permissionGranted", permissionGranted)
        payload.put("pending", prefs.getString(AutoSyncWorker.KEY_PENDING, null) != null)
        prefs.getString(AutoSyncWorker.KEY_LAST_RUN, null)?.let { payload.put("lastRun", it) }
        prefs.getString(AutoSyncWorker.KEY_LAST_ERROR, null)?.let { payload.put("lastError", it) }
        return payload
    }
}
