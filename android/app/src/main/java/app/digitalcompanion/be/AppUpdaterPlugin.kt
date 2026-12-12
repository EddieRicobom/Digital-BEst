package app.digitalcompanion.be

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.getcapacitor.JSObject
import com.getcapacitor.Plugin
import com.getcapacitor.PluginCall
import com.getcapacitor.PluginMethod
import com.getcapacitor.annotation.CapacitorPlugin
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import org.json.JSONObject

@CapacitorPlugin(name = "AppUpdater")
class AppUpdaterPlugin : Plugin() {
    private val executor = Executors.newSingleThreadExecutor()
    private val api = "https://api.github.com/repos/EddieRicobom/Digital-BEst/releases/latest"

    private data class Release(val code: Long, val name: String, val downloadUrl: String)

    private fun installedCode(): Long {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        return if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    }

    private fun latest(): Release {
        val connection = URL(api).openConnection() as HttpURLConnection
        connection.connectTimeout = 15000
        connection.readTimeout = 20000
        connection.setRequestProperty("Accept", "application/vnd.github+json")
        connection.setRequestProperty("User-Agent", "Digital-BEst-Updater")
        try {
            if (connection.responseCode != 200) throw IllegalStateException("GitHub indisponível (HTTP ${connection.responseCode}).")
            val release = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
            val tag = release.getString("tag_name")
            val code = Regex("^android-([0-9]+)$").matchEntire(tag)?.groupValues?.get(1)?.toLongOrNull()
                ?: throw IllegalStateException("Versão publicada em formato inválido.")
            val assets = release.getJSONArray("assets")
            val asset = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name") == "digital-companion.apk" }
                ?: throw IllegalStateException("APK não encontrado na versão publicada.")
            val url = asset.getString("browser_download_url")
            val expected = "https://github.com/EddieRicobom/Digital-BEst/releases/download/$tag/digital-companion.apk"
            if (url != expected) throw IllegalStateException("Endereço do APK inválido.")
            return Release(code, release.optString("name", tag), url)
        } finally {
            connection.disconnect()
        }
    }

    @PluginMethod
    fun check(call: PluginCall) {
        executor.execute {
            try {
                val release = latest()
                val current = installedCode()
                call.resolve(JSObject().apply {
                    put("available", release.code > current)
                    put("currentVersionCode", current)
                    put("latestVersionCode", release.code)
                    put("versionName", release.name)
                })
            } catch (e: Exception) {
                call.reject(e.message ?: "Não foi possível verificar atualizações.", null, e)
            }
        }
    }

    @PluginMethod
    fun install(call: PluginCall) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            try {
                activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")))
                call.resolve(JSObject().put("permissionRequired", true))
            } catch (e: Exception) {
                call.reject("Não foi possível abrir a permissão de instalação.", null, e)
            }
            return
        }
        executor.execute {
            try {
                val release = latest()
                if (release.code <= installedCode()) throw IllegalStateException("O aplicativo já está atualizado.")
                val file = File(context.cacheDir, "digital-companion-update.apk")
                val connection = URL(release.downloadUrl).openConnection() as HttpURLConnection
                connection.connectTimeout = 15000
                connection.readTimeout = 60000
                connection.setRequestProperty("User-Agent", "Digital-BEst-Updater")
                try {
                    if (connection.responseCode != 200) throw IllegalStateException("Falha ao baixar atualização (HTTP ${connection.responseCode}).")
                    connection.inputStream.use { input -> file.outputStream().use { output ->
                        val buffer = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 500L * 1024 * 1024) throw IllegalStateException("APK excede o tamanho permitido.")
                            output.write(buffer, 0, count)
                        }
                    } }
                } finally { connection.disconnect() }
                @Suppress("DEPRECATION")
                val archive = context.packageManager.getPackageArchiveInfo(file.absolutePath, 0)
                    ?: throw IllegalStateException("APK baixado é inválido.")
                val archiveCode = if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode else @Suppress("DEPRECATION") archive.versionCode.toLong()
                if (archive.packageName != context.packageName || archiveCode != release.code)
                    throw IllegalStateException("APK não corresponde à versão publicada.")
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                activity.runOnUiThread {
                    try {
                        activity.startActivity(intent)
                        call.resolve(JSObject().put("permissionRequired", false))
                    } catch (e: Exception) {
                        call.reject("Não foi possível abrir o instalador Android.", null, e)
                    }
                }
            } catch (e: Exception) {
                call.reject(e.message ?: "Não foi possível baixar a atualização.", null, e)
            }
        }
    }

    override fun handleOnDestroy() {
        executor.shutdown()
        super.handleOnDestroy()
    }
}
