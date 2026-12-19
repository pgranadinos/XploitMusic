package com.xploitmusic.app.core.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import com.xploitmusic.app.core.audio.AudioOutput
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileWriter
import java.io.PrintWriter
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlaybackLogManager @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val _currentNetworkType = MutableStateFlow("UNKNOWN")
    val currentNetworkType: StateFlow<String> = _currentNetworkType.asStateFlow()

    private val _keepForegroundForPendingResume = MutableStateFlow(false)
    val keepForegroundForPendingResume: StateFlow<Boolean> = _keepForegroundForPendingResume.asStateFlow()

    /** True mientras la app tiene al menos una Activity en primer plano. */
    @Volatile
    private var appInForeground = false

    val isAppInForeground: Boolean
        get() = appInForeground

    fun setKeepForegroundForPendingResume(keep: Boolean, reason: String) {
        // Si la espera de red se inicia cuando la app ya está en segundo plano
        // y la salida es el altavoz, se exige play manual (carrera onStop ->
        // error de red). Con audífonos/cable se permite reconectar.
        if (keep && !appInForeground && !currentAudioOutput.isExternalDevice &&
            !autoResumeBlockedByBackground
        ) {
            autoResumeBlockedByBackground = true
            log("GUARD", "WARN", "Espera de red iniciada en segundo plano sin salida externa ($reason): se exige play manual")
        }
        if (_keepForegroundForPendingResume.value != keep) {
            _keepForegroundForPendingResume.value = keep
            log("FOREGROUND_FLAG", "INFO", "keepForegroundForPendingResume=$keep (motivo=$reason)")
        }
    }

    // ── Guard de reanudación automática (R1 + R2) ──────────────────────────

    @Volatile
    private var currentAudioOutput: AudioOutput = AudioOutput.UNKNOWN

    /** Última salida de audio conocida (se refresca en cada evento relevante). */
    val audioOutput: AudioOutput
        get() = currentAudioOutput

    @Volatile
    private var autoResumeBlocked = false

    /**
     * La app pasó a segundo plano mientras esperaba red y el audio saldría por
     * el altavoz. Se exige play manual para evitar que la música arranque sola
     * cuando el usuario no está mirando. Con audífonos/cable no se activa.
     */
    @Volatile
    private var autoResumeBlockedByBackground = false

    @Volatile
    private var autoResumeBlockReason: String? = null

    /** Salida de audio existente en el momento de la última pausa por red. */
    @Volatile
    private var routeAtNetworkPause: AudioOutput? = null

    @Volatile
    private var appPauseRequestedAtMs: Long = 0L

    @Volatile
    private var appPlayRequestedAtMs: Long = 0L

    @Volatile
    private var lastAppPauseAtMs: Long = 0L

    /** Hay una espera de red en curso (para reanudar) o se registró una pausa por red. */
    private val isWaitingForNetwork: Boolean
        get() = _keepForegroundForPendingResume.value || routeAtNetworkPause != null

    /** Expuesto para que el servicio pueda reanudar cuando no hay ViewModel. */
    val hasPendingNetworkResume: Boolean
        get() = isWaitingForNetwork

    /**
     * En segundo plano solo se bloquea si la salida no es privada
     * (altavoz). Con audífonos/cable/Bluetooth la reanudación sigue siendo
     * segura y se permite aunque la app no esté visible.
     */
    val isAutoResumeBlocked: Boolean
        get() = autoResumeBlocked || autoResumeBlockedByBackground ||
            (isWaitingForNetwork && !appInForeground && !currentAudioOutput.isExternalDevice)

    /**
     * Marca una pausa iniciada por la propia app (no por el usuario).
     * La ventana es corta: solo cubre el viaje MediaController -> sesión.
     */
    fun expectAppPause() {
        appPauseRequestedAtMs = System.currentTimeMillis()
        lastAppPauseAtMs = appPauseRequestedAtMs
    }

    fun consumeAppPause(): Boolean {
        val requestedAt = appPauseRequestedAtMs
        if (requestedAt <= 0L) return false
        appPauseRequestedAtMs = 0L
        return System.currentTimeMillis() - requestedAt <= APP_PAUSE_WINDOW_MS
    }

    /**
     * Media3 puede entregar la misma pausa dos veces (la marca solo se
     * consume una vez). La segunda entrega es de la app, no del usuario.
     */
    fun isRecentAppPause(): Boolean =
        System.currentTimeMillis() - lastAppPauseAtMs <= APP_PAUSE_REPEAT_WINDOW_MS

    fun expectAppPlay() {
        appPlayRequestedAtMs = System.currentTimeMillis()
    }

    fun consumeAppPlay(): Boolean {
        val requestedAt = appPlayRequestedAtMs
        if (requestedAt <= 0L) return false
        appPlayRequestedAtMs = 0L
        return System.currentTimeMillis() - requestedAt <= APP_PLAY_WINDOW_MS
    }

    fun blockAutoResume(reason: String) {
        if (!autoResumeBlocked || autoResumeBlockReason != reason) {
            autoResumeBlocked = true
            autoResumeBlockReason = reason
            log("GUARD", "WARN", "Reanudación automática BLOQUEADA: $reason")
        }
    }

    /** Acción explícita del usuario (play UI, notificación, casco o cambio de canción). */
    fun onUserPlay(reason: String) {
        if (autoResumeBlocked || autoResumeBlockedByBackground || routeAtNetworkPause != null ||
            _keepForegroundForPendingResume.value) {
            autoResumeBlocked = false
            autoResumeBlockedByBackground = false
            autoResumeBlockReason = null
            routeAtNetworkPause = null
            setKeepForegroundForPendingResume(false, "user-play:$reason")
            log("GUARD", "INFO", "Reanudación automática DESBLOQUEADA por acción del usuario: $reason")
        }
    }

    fun onAppForegrounded() {
        appInForeground = true
    }

    /**
     * Si la app se va a segundo plano mientras espera red y el audio saldría
     * por el altavoz, se bloquea la reanudación automática. Volver a primer
     * plano no la desbloquea: solo un play explícito del usuario.
     *
     * Con audífonos/cable/Bluetooth conectados no se bloquea (escenario 4).
     */
    fun onAppBackgrounded() {
        appInForeground = false
        if (isWaitingForNetwork && !currentAudioOutput.isExternalDevice &&
            !autoResumeBlockedByBackground
        ) {
            autoResumeBlockedByBackground = true
            log("GUARD", "WARN", "App en segundo plano esperando red sin salida externa: se exige play manual")
        }
    }

    /** Pausa solicitada desde notificación, AVRCP o botón del casco. */
    fun onExternalPause(reason: String) {
        blockAutoResume("pausa-externa:$reason")
    }

    /** Guarda la salida de audio para compararla cuando vuelva la red. */
    fun onNetworkPause() {
        recordNetworkPauseOutput(refreshAudioOutput())
    }

    internal fun recordNetworkPauseOutput(output: AudioOutput?) {
        routeAtNetworkPause = output
        // Mantiene sincronizada la salida conocida para decidir si una
        // reanudación en segundo plano es privada (audífonos) o no.
        if (output != null) currentAudioOutput = output
        log("GUARD", "INFO", "Pausa por red: salida registrada=$output")
    }

    fun onPlaybackStarted() {
        if (routeAtNetworkPause != null) {
            routeAtNetworkPause = null
            log("GUARD", "INFO", "Reproducción iniciada: se limpia la ruta de la pausa por red")
        }
    }

    /** True si la salida privada que había al pausar por red ya no está. */
    fun isRouteChangedSinceNetworkPause(): Boolean {
        val previous = routeAtNetworkPause ?: return false
        return AudioOutput.isRouteDeterioration(previous, refreshAudioOutput())
    }

    fun refreshAudioOutput(): AudioOutput {
        val output = readCurrentAudioOutput()
        currentAudioOutput = output
        return output
    }

    /**
     * Debe invocarse en onAudioDevicesAdded/Removed. Si se perdió la última
     * salida externa, bloquea cualquier reanudación automática.
     */
    fun onAudioOutputDevicesChanged() {
        val previous = currentAudioOutput
        val current = refreshAudioOutput()
        if (previous.isExternalDevice && !current.isExternalDevice) {
            blockAutoResume("salida-externa-perdida:$previous->$current")
        } else {
            log("AUDIO_OUTPUT", "INFO", "Salida de audio actualizada: $previous -> $current")
        }
    }

    private fun readCurrentAudioOutput(): AudioOutput {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
            ?: return AudioOutput.UNKNOWN
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.M) {
            return AudioOutput.UNKNOWN
        }
        val types = audioManager
            .getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
            .map { it.type }
        return AudioOutput.fromDeviceTypes(types)
    }

    @Volatile var lastNetworkEventTimeMs: Long = System.currentTimeMillis()

    private val _networkEvents = MutableSharedFlow<String>(replay = 1, extraBufferCapacity = 16)
    val networkEvents: SharedFlow<String> = _networkEvents.asSharedFlow()
    companion object {
        private const val TAG = "XploitPlaybackAudit"
        private const val LOG_DIR = "logs"
        private const val LOG_FILE_NAME = "playback_audit.log"
        private const val ROTATED_LOG_FILE_NAME = "playback_audit.1.log"
        private const val MAX_LOG_FILE_SIZE_BYTES = 2 * 1024 * 1024L // 2 MB
        private const val APP_PAUSE_WINDOW_MS = 750L
        private const val APP_PAUSE_REPEAT_WINDOW_MS = 1_200L
        private const val APP_PLAY_WINDOW_MS = 750L

        // Regex para capturar cualquier URL HTTP/HTTPS y extraer solo su dominio
        private val URL_REGEX = Regex("https?://([^/\\s?#]+)\\S*", RegexOption.IGNORE_CASE)

        /**
         * Sanitiza el mensaje reduciendo cualquier URL completa a solo su nombre de dominio.
         * Elimina tokens, query params y paths por privacidad.
         */
        internal fun sanitizeMessage(msg: String): String {
            return msg.replace(URL_REGEX) { match ->
                val fullUrl = match.value
                val domain = try {
                    URI(fullUrl).host ?: match.groupValues.getOrNull(1) ?: "url_desconocida"
                } catch (_: Exception) {
                    match.groupValues.getOrNull(1) ?: "url_desconocida"
                }
                domain
            }
        }
    }

    // Cola asíncrona de un solo hilo para garantizar que log() nunca bloquee el hilo llamante
    private val singleThreadExecutor = Executors.newSingleThreadExecutor()
    private val singleThreadDispatcher = singleThreadExecutor.asCoroutineDispatcher()
    private val writeScope = CoroutineScope(SupervisorJob() + singleThreadDispatcher)

    private val logDir: File
        get() {
            val dir = File(context.filesDir, LOG_DIR)
            if (!dir.exists()) dir.mkdirs()
            return dir
        }

    private val logFile: File
        get() = File(logDir, LOG_FILE_NAME)

    private val rotatedLogFile: File
        get() = File(logDir, ROTATED_LOG_FILE_NAME)

    fun logSessionHeader(
        versionName: String,
        versionCode: Int,
        gitHash: String,
        model: String,
        androidRelease: String,
        sdkInt: Int
    ) {
        val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
        val header = buildString {
            appendLine("==================== NUEVA SESIÓN ====================")
            appendLine("Versión: v$versionName ($versionCode) | Git: $gitHash")
            appendLine("Dispositivo: $model | Android: $androidRelease (API $sdkInt)")
            appendLine("Fecha de inicio: $timestamp")
            appendLine("======================================================")
        }
        writeScope.launch {
            writeLineToFile(header, skipTimestamp = true)
        }
    }

    fun log(category: String, level: String, message: String) {
        // (a) Sanitiza el mensaje UNA sola vez y usa ese mismo texto para Logcat y para el archivo
        val sanitized = sanitizeMessage(message)

        // Logcat inmediato
        when (level.uppercase(Locale.US)) {
            "ERROR" -> Log.e("$TAG-$category", sanitized)
            "WARN" -> Log.w("$TAG-$category", sanitized)
            else -> Log.d("$TAG-$category", sanitized)
        }

        // (b) Escritura asíncrona no bloqueante
        writeScope.launch {
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US).format(Date())
            val line = "[$timestamp] [$level] [$category] $sanitized"
            writeLineToFile(line, skipTimestamp = true)
        }
    }

    fun markManualProblem() {
        val timeStr = SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(Date())
        log("USER_MARK", "WARN", "=== MARCA MANUAL === [$timeStr]")
    }

    private fun writeLineToFile(line: String, skipTimestamp: Boolean = false) {
        try {
            val file = logFile
            // (d) Rotación de archivos al superar 2 MB
            if (file.exists() && file.length() >= MAX_LOG_FILE_SIZE_BYTES) {
                val rotated = rotatedLogFile
                if (rotated.exists()) rotated.delete()
                file.renameTo(rotated)
            }

            FileWriter(logFile, true).use { fw ->
                PrintWriter(fw).use { pw ->
                    pw.println(line)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write audit log line", e)
        }
    }

    suspend fun readLastLines(lineCount: Int = 200): String {
        return withContext(singleThreadDispatcher) {
            val file = logFile
            if (!file.exists()) {
                "No hay registros de auditoría aún."
            } else {
                try {
                    val lines = file.readLines()
                    if (lines.isEmpty()) {
                        "Archivo de auditoría vacío."
                    } else {
                        val tail = if (lines.size > lineCount) lines.takeLast(lineCount) else lines
                        tail.joinToString("\n")
                    }
                } catch (e: Exception) {
                    "Error al leer la bitácora: ${e.message}"
                }
            }
        }
    }

    suspend fun clearLogs() {
        withContext(singleThreadDispatcher) {
            try {
                if (logFile.exists()) {
                    logFile.delete()
                }
                if (rotatedLogFile.exists()) {
                    rotatedLogFile.delete()
                }
                Unit
            } catch (e: Exception) {
                Log.e(TAG, "Error clearing logs", e)
            }
        }
    }

    fun resolveNetworkType(caps: android.net.NetworkCapabilities?, activeNetwork: android.net.Network?): String {
        if (activeNetwork == null || caps == null) return "Sin red"
        return when {
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "Datos móviles"
            caps.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) -> "Ethernet"
            else -> "Red conectada"
        }
    }

    private val validatedNetworks = java.util.concurrent.ConcurrentHashMap.newKeySet<android.net.Network>()

    fun getBestValidatedNetwork(connectivityManager: android.net.ConnectivityManager): android.net.Network? {
        synchronized(validatedNetworks) {
            val nets = validatedNetworks.toList()
            if (nets.isEmpty()) return null

            // Priority 1: Wi-Fi
            nets.find { net ->
                val caps = connectivityManager.getNetworkCapabilities(net)
                caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
            }?.let { return it }

            // Priority 2: Ethernet
            nets.find { net ->
                val caps = connectivityManager.getNetworkCapabilities(net)
                caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_ETHERNET) == true
            }?.let { return it }

            // Priority 3: Cellular (Datos móviles)
            nets.find { net ->
                val caps = connectivityManager.getNetworkCapabilities(net)
                caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) == true
            }?.let { return it }

            // Priority 4: Active network only if none of above validated
            val activeNet = connectivityManager.activeNetwork
            if (activeNet != null && activeNet in validatedNetworks) {
                return activeNet
            }

            return nets.firstOrNull()
        }
    }

    fun startNetworkMonitoring() {
        try {
            val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager ?: return

            fun refreshNetworkState(eventTag: String, eventNet: android.net.Network?) {
                synchronized(validatedNetworks) {
                    val activeNet = connectivityManager.activeNetwork
                    val netToUse = getBestValidatedNetwork(connectivityManager)
                    val capsToUse = netToUse?.let { connectivityManager.getNetworkCapabilities(it) } ?: (activeNet?.let { connectivityManager.getNetworkCapabilities(it) })

                    val hasValidated = validatedNetworks.isNotEmpty()
                    val newType = if (hasValidated && netToUse != null) {
                        resolveNetworkType(capsToUse, netToUse)
                    } else {
                        "Sin red"
                    }

                    val previousType = _currentNetworkType.value
                    lastNetworkEventTimeMs = System.currentTimeMillis()

                    log("RED_ESTADO", "INFO", "refreshNetworkState ($eventTag): eventNet=$eventNet | activeNet=$activeNet | validatedCount=${validatedNetworks.size} | type=$newType | validated=$hasValidated")

                    if (newType != previousType) {
                        _currentNetworkType.value = newType
                        _networkEvents.tryEmit(newType)
                        log("NETWORK", "INFO", "Estado de red cambiado ($eventTag): $previousType -> $newType (validadas=${validatedNetworks.size})")
                    }
                }
            }

            val request = android.net.NetworkRequest.Builder()
                .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
                .addTransportType(android.net.NetworkCapabilities.TRANSPORT_CELLULAR)
                .addTransportType(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
                .build()

            connectivityManager.registerNetworkCallback(request, object : android.net.ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: android.net.Network) {
                    val caps = connectivityManager.getNetworkCapabilities(network)
                    if (caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) {
                        validatedNetworks.add(network)
                    }
                    refreshNetworkState("onAvailable", network)
                }

                override fun onCapabilitiesChanged(network: android.net.Network, caps: android.net.NetworkCapabilities) {
                    val isValidated = caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    if (isValidated) {
                        validatedNetworks.add(network)
                    } else {
                        validatedNetworks.remove(network)
                    }
                    refreshNetworkState("onCapabilitiesChanged", network)
                }

                override fun onLost(network: android.net.Network) {
                    validatedNetworks.remove(network)
                    refreshNetworkState("onLost", network)
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "Network monitoring registration failed: ${e.message}")
        }
    }

    fun logAudioOutputRoute() {
        val output = refreshAudioOutput()
        val description = when (output) {
            AudioOutput.BLUETOOTH -> "Bluetooth"
            AudioOutput.USB -> "USB"
            AudioOutput.WIRED -> "Auriculares"
            AudioOutput.SPEAKER -> "Altavoz"
            AudioOutput.UNKNOWN -> "Desconocida"
        }
        log("AUDIO_OUTPUT", "INFO", "Salida de audio al iniciar canción: $description")
    }

    fun getShareIntent(): Intent? {
        val file = logFile
        if (!file.exists() || file.length() == 0L) return null

        val authority = "${context.packageName}.fileprovider"
        val contentUri: Uri = FileProvider.getUriForFile(context, authority, file)

        return Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "Bitácora de Diagnóstico XploitMusic")
            putExtra(Intent.EXTRA_STREAM, contentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
