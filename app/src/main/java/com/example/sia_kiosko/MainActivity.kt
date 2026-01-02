package com.example.sia_kiosko

import android.Manifest
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.Login
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.*
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors
import kotlin.coroutines.resume

// =====================================================
// CONFIG
// =====================================================
private const val API_BASE = "https://arma2.com.mx/SIA/API"
private const val API_KEY  = "k8sd7f9a2v1b4mzqp0xlj5ngtu3wrceh"
private const val AUTH_URL = "$API_BASE/auth"
private const val EMP_URL  = "$API_BASE/employees"

private const val LUXAND_URL = "https://api.luxand.cloud/photo/similarity"
private const val LUXAND_TOKEN = "a5da54250240419999df7a0dfa36cd3d"

// =====================================================
// MAIN
// =====================================================
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                Surface {
                    AppRoot()
                }
            }
        }
    }
}

@Composable
private fun AppRoot() {
    var screen by remember { mutableStateOf("login") } // login | tabs
    if (screen == "login") {
        LoginScreen(
            onLoginSuccess = { screen = "tabs" }
        )
    } else {
        HomeTabs()
    }
}

// =====================================================
// TABS (Entrada / Salida)
// =====================================================
@Composable
private fun HomeTabs() {
    var tab by remember { mutableStateOf(0) } // 0 entrada, 1 salida

    Scaffold(
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    icon = { Icon(Icons.Filled.Login, contentDescription = "Entrada") },
                    label = { Text("Entrada") }
                )
                NavigationBarItem(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    icon = { Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "Salida") },
                    label = { Text("Salida") }
                )
            }
        }
    ) { padding ->
        Box(Modifier.padding(padding)) {
            if (tab == 0) {
                RegistroScreen(
                    titulo = "Registra tu ENTRADA",
                    modoSalida = false
                )
            } else {
                RegistroScreen(
                    titulo = "Registra tu SALIDA",
                    modoSalida = true
                )
            }
        }
    }
}

// =====================================================
// LOGIN (bonito + biometrico + token)
// =====================================================
@Composable
private fun LoginScreen(
    onLoginSuccess: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var emp by remember { mutableStateOf<Empleado?>(null) }
    var faceEmpleadoFile by remember { mutableStateOf<File?>(null) }
    var selfieFile by remember { mutableStateOf<File?>(null) }

    var pct by remember { mutableStateOf<Double?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(14.dp))
        Text("Login", fontSize = 30.sp, fontWeight = FontWeight.Bold)

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("RFC / CURP") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            modifier = Modifier.fillMaxWidth().height(52.dp),
            enabled = !loading,
            onClick = {
                if (query.isBlank()) {
                    error = "Ingresa RFC o CURP"
                    return@Button
                }
                loading = true
                error = null
                msg = null
                pct = null
                emp = null
                faceEmpleadoFile = null
                selfieFile = null

                scope.launch {
                    val r = searchUser(context, query.trim()) // login usa mismo response
                    loading = false

                    r.fold(
                        onSuccess = { e ->
                            emp = e
                            // bajar foto del empleado
                            scope.launch {
                                val f = downloadEmployeePhoto(context, e.fotos)
                                faceEmpleadoFile = f
                            }
                        },
                        onFailure = {
                            error = it.message ?: "Error"
                        }
                    )
                }
            }
        ) { Text(if (loading) "BUSCANDO..." else "BUSCAR", fontSize = 16.sp) }

        if (error != null) {
            Text(error!!, color = MaterialTheme.colorScheme.error)
        }

        if (emp != null) {
            EmpleadoCard(emp!!)

            BiometricoCameraCard(
                enabled = (faceEmpleadoFile != null),
                buttonText = "CAPTURAR Y COMPARAR",
                onCaptured = { file ->
                    selfieFile = file
                    val faceEmp = faceEmpleadoFile
                    val empNow = emp
                    if (faceEmp == null || empNow == null) {
                        msg = "Primero busca empleado (y espera la foto)."
                        return@BiometricoCameraCard
                    }

                    scope.launch {
                        loading = true
                        msg = "Comparando..."
                        pct = null

                        val simRes = luxandSimilarityPercent(faceEmp, file)
                        loading = false

                        simRes.fold(
                            onSuccess = { percent ->
                                pct = percent
                                if (percent >= 70.0) {
                                    msg = "APROBADO (${String.format("%.2f", percent)}%)"

                                    // ✅ biometrico_login (saca token y lo guarda)
                                    scope.launch {
                                        val loginRes = biometricoLoginApi(context, empNow.id)
                                        loginRes.fold(
                                            onSuccess = {
                                                onLoginSuccess()
                                            },
                                            onFailure = {
                                                msg = "Aprobado pero falló login JWT: ${it.message}"
                                            }
                                        )
                                    }
                                } else {
                                    msg = "NO APROBADO (${String.format("%.2f", percent)}%)"
                                }
                            },
                            onFailure = {
                                msg = "Luxand error: ${it.message}"
                            }
                        )
                    }
                }
            )

            if (pct != null) {
                Text("Similitud: ${String.format("%.2f", pct)}%")
            }
            if (msg != null) {
                Text(msg!!)
            }
        }

        Spacer(Modifier.height(22.dp))
    }
}

// =====================================================
// ENTRADA / SALIDA (mismo flujo, cambia: salida=true + registro salida)
// + Ubicación + Alerta + Reset UI
// =====================================================
@Composable
private fun RegistroScreen(
    titulo: String,
    modoSalida: Boolean
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()

    // ---- permisos ubicación ----
    var hasLocPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        )
    }
    val requestLocPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { perms ->
        hasLocPermission = perms[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                perms[Manifest.permission.ACCESS_COARSE_LOCATION] == true
    }

    // ---- UI state ----
    var query by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    var emp by remember { mutableStateOf<Empleado?>(null) }
    var faceEmpleadoFile by remember { mutableStateOf<File?>(null) }
    var pct by remember { mutableStateOf<Double?>(null) }
    var msg by remember { mutableStateOf<String?>(null) }

    // ---- alerta OK + reset ----
    var showOkDialog by remember { mutableStateOf(false) }
    var okText by remember { mutableStateOf("") }

    fun resetPantalla() {
        query = ""
        emp = null
        faceEmpleadoFile = null
        pct = null
        msg = null
        error = null
        loading = false
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Spacer(Modifier.height(18.dp))
        Text(titulo, fontSize = 26.sp, fontWeight = FontWeight.Bold)

        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text("RFC / CURP") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Button(
            modifier = Modifier.fillMaxWidth().height(52.dp),
            enabled = !loading,
            onClick = {
                if (query.isBlank()) {
                    error = "Ingresa RFC o CURP"
                    return@Button
                }
                loading = true
                error = null
                msg = null
                pct = null
                emp = null
                faceEmpleadoFile = null

                scope.launch {
                    val r = getEmpleadoBiometricoApi(context, query.trim(), salida = modoSalida)
                    loading = false
                    r.fold(
                        onSuccess = { e ->
                            emp = e
                            scope.launch {
                                faceEmpleadoFile = downloadEmployeePhoto(context, e.fotos)
                            }
                        },
                        onFailure = { error = it.message ?: "Error" }
                    )
                }
            }
        ) { Text(if (loading) "BUSCANDO..." else "BUSCAR", fontSize = 16.sp) }

        if (error != null) {
            Text(error!!, color = MaterialTheme.colorScheme.error)
        }

        if (emp != null) {
            EmpleadoCard(emp!!)

            BiometricoCameraCard(
                enabled = (faceEmpleadoFile != null),
                buttonText = if (!modoSalida) "CAPTURAR Y REGISTRAR ENTRADA" else "CAPTURAR Y REGISTRAR SALIDA",
                onCaptured = { selfie ->
                    val faceEmp = faceEmpleadoFile
                    val empNow = emp
                    if (faceEmp == null || empNow == null) {
                        msg = "Primero busca empleado (y espera la foto)."
                        return@BiometricoCameraCard
                    }

                    scope.launch {
                        loading = true
                        msg = "Comparando..."
                        pct = null

                        val simRes = luxandSimilarityPercent(faceEmp, selfie)
                        loading = false

                        simRes.fold(
                            onSuccess = { percent ->
                                pct = percent
                                if (percent >= 70.0) {
                                    msg = "APROBADO (${String.format("%.2f", percent)}%). Registrando..."

                                    // ✅ pedir permiso ubicación si no está
                                    if (!hasLocPermission) {
                                        requestLocPermission.launch(
                                            arrayOf(
                                                Manifest.permission.ACCESS_FINE_LOCATION,
                                                Manifest.permission.ACCESS_COARSE_LOCATION
                                            )
                                        )
                                        msg = "Permite ubicación para registrar latitud/longitud."
                                        return@fold
                                    }

                                    scope.launch {
                                        val regRes = if (!modoSalida) {
                                            registroEmpleadoBiometricoEntrada(context, empNow.id)
                                        } else {
                                            registroEmpleadoBiometricoSalida(context, empNow.id)
                                        }

                                        regRes.fold(
                                            onSuccess = { m ->
                                                okText = m.ifBlank {
                                                    if (!modoSalida) "Entrada registrada" else "Salida registrada"
                                                }
                                                showOkDialog = true
                                                resetPantalla()
                                            },
                                            onFailure = { e ->
                                                msg = "Aprobado pero falló registro: ${e.message}"
                                            }
                                        )
                                    }
                                } else {
                                    msg = "NO APROBADO (${String.format("%.2f", percent)}%)"
                                }
                            },
                            onFailure = { msg = "Luxand error: ${it.message}" }
                        )
                    }
                }
            )

            if (pct != null) Text("Similitud: ${String.format("%.2f", pct)}%")
            if (msg != null) Text(msg!!)
        }

        Spacer(Modifier.height(22.dp))
    }

    if (showOkDialog) {
        AlertDialog(
            onDismissRequest = { showOkDialog = false },
            title = { Text("Listo") },
            text = { Text(okText) },
            confirmButton = {
                TextButton(onClick = { showOkDialog = false }) { Text("OK") }
            }
        )
    }
}

// =====================================================
// UI: Card bonito empleado
// =====================================================
@Composable
private fun EmpleadoCard(e: Empleado) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(6.dp)
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(e.nombreCompleto.ifBlank { "SIN NOMBRE" }, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            Text("No. empleado: ${e.no_empleado}")
            Divider()
            Text("CURP: ${e.curp}")
            Text("RFC: ${e.rfc}")
        }
    }
}

// =====================================================
// CAMERA CARD (estable, sin findActivity, con permisos)
// =====================================================
@Composable
private fun BiometricoCameraCard(
    enabled: Boolean,
    buttonText: String,
    onCaptured: (File) -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val mainExecutor = remember { ContextCompat.getMainExecutor(context) }
    val ioExecutor = remember { Executors.newSingleThreadExecutor() }

    var imageCapture by remember { mutableStateOf<ImageCapture?>(null) }
    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }

    val requestPermission = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        elevation = CardDefaults.cardElevation(6.dp)
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Cámara", style = MaterialTheme.typography.titleMedium)

            if (!hasPermission) {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = { requestPermission.launch(Manifest.permission.CAMERA) }
                ) { Text("PERMITIR CÁMARA") }
                return@Column
            }

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(420.dp)
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { ctx ->
                        val previewView = PreviewView(ctx)

                        val providerFuture = ProcessCameraProvider.getInstance(ctx)
                        providerFuture.addListener({
                            val cameraProvider = providerFuture.get()

                            val preview = Preview.Builder().build().also {
                                it.setSurfaceProvider(previewView.surfaceProvider)
                            }

                            val capture = ImageCapture.Builder()
                                .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
                                .build()

                            imageCapture = capture

                            cameraProvider.unbindAll()
                            cameraProvider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_FRONT_CAMERA,
                                preview,
                                capture
                            )
                        }, mainExecutor)

                        previewView
                    }
                )

                Button(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(12.dp)
                        .fillMaxWidth(),
                    enabled = enabled,
                    onClick = {
                        val cap = imageCapture ?: return@Button
                        val file = File(context.cacheDir, "selfie.jpg")

                        val output = ImageCapture.OutputFileOptions.Builder(file).build()
                        cap.takePicture(output, ioExecutor, object : ImageCapture.OnImageSavedCallback {
                            override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                mainExecutor.execute { onCaptured(file) }
                            }

                            override fun onError(exception: ImageCaptureException) {
                                // no crashear
                            }
                        })
                    }
                ) {
                    Text(buttonText)
                }
            }
        }
    }
}

// =====================================================
// MODELO
// =====================================================
private data class Empleado(
    val id: String,
    val nombreCompleto: String,
    val no_empleado: String,
    val curp: String,
    val rfc: String,
    val fotos: String
)

// =====================================================
// API: getEmpleadoBiometrico (login/entrada/salida)
// =====================================================
private suspend fun getEmpleadoBiometricoApi(
    context: Context,
    query: String,
    salida: Boolean
): Result<Empleado> = withContext(Dispatchers.IO) {
    try {
        val client = OkHttpClient()

        val json = JSONObject().apply {
            put("action", "getEmpleadoBiometrico")
            put("query", query)
            if (salida) put("salida", true)
        }.toString()

        val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())

        val token = prefs(context).getString("token", null)

        val req = Request.Builder()
            .url(EMP_URL)
            .addHeader("Content-Type", "application/json")
            .addHeader("X-API-KEY", API_KEY)
            .apply {
                if (!token.isNullOrBlank()) {
                    addHeader("Authorization", "Bearer $token")
                }
            }
            .post(body)
            .build()

        client.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) return@withContext Result.failure(RuntimeException("HTTP ${res.code}: $raw"))

            val obj = JSONObject(raw)
            if (obj.optString("status") != "ok") {
                return@withContext Result.failure(RuntimeException(obj.optString("message", "Error API")))
            }

            val arr: JSONArray = obj.optJSONArray("data") ?: JSONArray()
            if (arr.length() == 0) return@withContext Result.failure(RuntimeException("Sin resultados"))

            val e = arr.getJSONObject(0)

            val empleado = Empleado(
                id = e.optString("id"),
                nombreCompleto = e.optString("nombreCompleto"),
                no_empleado = e.optString("no_empleado"),
                curp = e.optString("curp"),
                rfc = e.optString("rfc"),
                fotos = e.optString("fotos")
            )

            Result.success(empleado)
        }
    } catch (e: Exception) {
        Result.failure(e)
    }
}

private suspend fun searchUser(
    context: Context,
    query: String
): Result<Empleado> = withContext(Dispatchers.IO) {
    try {
        val client = OkHttpClient()

        val json = JSONObject().apply {
            put("action", "searchUser")
            put("query", query)
        }.toString()

        val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())

        val req = Request.Builder()
            .url(AUTH_URL)
            .addHeader("Content-Type", "application/json")
            .addHeader("X-API-KEY", API_KEY)
            .post(body)
            .build()

        client.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) return@withContext Result.failure(RuntimeException("HTTP ${res.code}: $raw"))

            val obj = JSONObject(raw)
            if (obj.optString("status") != "ok") {
                return@withContext Result.failure(RuntimeException(obj.optString("message", "Error API")))
            }

            val arr: JSONArray = obj.optJSONArray("data") ?: JSONArray()
            if (arr.length() == 0) return@withContext Result.failure(RuntimeException("Sin resultados"))

            val e = arr.getJSONObject(0)

            val empleado = Empleado(
                id = e.optString("id"),
                nombreCompleto = e.optString("nombreCompleto"),
                no_empleado = e.optString("no_empleado"),
                curp = e.optString("curp"),
                rfc = e.optString("rfc"),
                fotos = e.optString("fotos")
            )

            Result.success(empleado)
        }
    } catch (e: Exception) {
        Result.failure(e)
    }
}

// =====================================================
// API: biometrico_login (JWT) -> guarda token + user_id
// =====================================================
private suspend fun biometricoLoginApi(
    context: Context,
    idEmpleado: String
): Result<Unit> = withContext(Dispatchers.IO) {
    try {
        val client = OkHttpClient()

        val json = JSONObject().apply {
            put("action", "biometrico_login")
            put("id", idEmpleado)
            put("biometrico_token", true)
        }.toString()

        val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())

        val req = Request.Builder()
            .url(AUTH_URL)
            .addHeader("Content-Type", "application/json")
            .addHeader("X-API-KEY", API_KEY)
            .post(body)
            .build()

        client.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) return@withContext Result.failure(RuntimeException("HTTP ${res.code}: $raw"))

            val obj = JSONObject(raw)
            if (obj.optString("status") != "ok") {
                return@withContext Result.failure(RuntimeException(obj.optString("message", "Login error")))
            }

            val token = obj.optString("token")
            val usuario = obj.optJSONObject("usuario")
            val userId = usuario?.optString("id") ?: idEmpleado

            prefs(context).edit()
                .putString("token", token)
                .putString("user_id", userId)
                .apply()

            Result.success(Unit)
        }
    } catch (e: Exception) {
        Result.failure(e)
    }
}

// =====================================================
// API: Registro asistencia (Entrada / Salida)
// - ahora manda lat/lon reales si se puede
// =====================================================
private suspend fun registroEmpleadoBiometricoEntrada(
    context: Context,
    idEmpleado: String
): Result<String> = registroEmpleadoBiometricoBase(context, idEmpleado, salida = false)

private suspend fun registroEmpleadoBiometricoSalida(
    context: Context,
    idEmpleado: String
): Result<String> = registroEmpleadoBiometricoBase(context, idEmpleado, salida = true)

private suspend fun registroEmpleadoBiometricoBase(
    context: Context,
    idEmpleado: String,
    salida: Boolean
): Result<String> = withContext(Dispatchers.IO) {
    try {
        val client = OkHttpClient()

        val token = prefs(context).getString("token", null)
        val capturista = prefs(context).getString("user_id", null)

        val ip = obtenerIP() // ipify
        val latLon = getLatLonOrNull(context) // ✅ AQUÍ ya trae lat/lon
        val lat = latLon?.first
        val lon = latLon?.second

        val json = JSONObject().apply {
            put("action", "registroEmpleadoBiometrico")
            put("ip", ip)
            put("id_empleado", idEmpleado.toIntOrNull() ?: idEmpleado)

            if (lat != null) put("lat", lat) else put("lat", JSONObject.NULL)
            if (lon != null) put("lon", lon) else put("lon", JSONObject.NULL)

            put("id_capturista", capturista ?: JSONObject.NULL)
            if (salida) put("salida", true)
        }.toString()

        val body = json.toRequestBody("application/json; charset=utf-8".toMediaType())

        val req = Request.Builder()
            .url(EMP_URL)
            .addHeader("Content-Type", "application/json")
            .addHeader("X-API-KEY", API_KEY)
            .apply {
                if (!token.isNullOrBlank()) addHeader("Authorization", "Bearer $token")
            }
            .post(body)
            .build()

        client.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            if (!res.isSuccessful) return@withContext Result.failure(RuntimeException("HTTP ${res.code}: $raw"))

            val obj = JSONObject(raw)
            if (obj.optString("status") == "error") {
                return@withContext Result.failure(
                    RuntimeException(obj.optString("message", obj.optString("mensaje", "Error registro")))
                )
            }

            val mensaje = obj.optString("message").ifBlank { obj.optString("mensaje", "Registro OK") }
            Result.success(mensaje)
        }
    } catch (e: Exception) {
        Result.failure(e)
    }
}

// =====================================================
// LUXAND: similarity -> Double %
// =====================================================
private suspend fun luxandSimilarityPercent(face1: File, face2: File): Result<Double> =
    withContext(Dispatchers.IO) {
        try {
            val client = OkHttpClient()
            val media = "image/jpeg".toMediaType()

            val body = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addFormDataPart("face1", "face1.jpg", face1.asRequestBody(media))
                .addFormDataPart("face2", "face2.jpg", face2.asRequestBody(media))
                .build()

            val req = Request.Builder()
                .url(LUXAND_URL)
                .addHeader("token", LUXAND_TOKEN)
                .post(body)
                .build()

            client.newCall(req).execute().use { res ->
                val raw = res.body?.string().orEmpty()
                if (!res.isSuccessful) {
                    return@withContext Result.failure(RuntimeException("Luxand HTTP ${res.code}: $raw"))
                }

                val obj = JSONObject(raw)

                // Luxand puede responder con "similarity" o con "score"
                val similarity = obj.optDouble("similarity", Double.NaN)
                val score = obj.optDouble("score", Double.NaN)

                val value = when {
                    !similarity.isNaN() -> similarity
                    !score.isNaN() -> score
                    else -> return@withContext Result.failure(RuntimeException("Respuesta Luxand inválida: $raw"))
                }

                val percent = if (value <= 1.0) value * 100.0 else value
                Result.success(percent)
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

// =====================================================
// LOCATION: lat/lon (FusedLocationProvider)
// =====================================================
private suspend fun getLatLonOrNull(context: Context, timeoutMs: Long = 8000L): Pair<Double, Double>? =
    withContext(Dispatchers.IO) {
        try {
            val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION)
            val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION)
            if (fine != PackageManager.PERMISSION_GRANTED && coarse != PackageManager.PERMISSION_GRANTED) {
                return@withContext null
            }

            val priority = if (fine == PackageManager.PERMISSION_GRANTED)
                Priority.PRIORITY_HIGH_ACCURACY
            else
                Priority.PRIORITY_BALANCED_POWER_ACCURACY

            val fused = LocationServices.getFusedLocationProviderClient(context)

            val loc: Location? = withTimeout(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    fused.getCurrentLocation(priority, null)
                        .addOnSuccessListener { cont.resume(it) }
                        .addOnFailureListener { cont.resume(null) }
                }
            }

            loc?.let { it.latitude to it.longitude }
        } catch (_: Exception) {
            null
        }
    }

// =====================================================
// HELPERS
// =====================================================
private fun prefs(context: Context): SharedPreferences =
    context.getSharedPreferences("sia_kiosko", Context.MODE_PRIVATE)

private suspend fun downloadEmployeePhoto(context: Context, url: String): File =
    withContext(Dispatchers.IO) {
        val client = OkHttpClient()
        val req = Request.Builder().url(url).build()
        client.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw RuntimeException("Foto HTTP ${res.code}")
            val bytes = res.body?.bytes() ?: throw RuntimeException("Foto vacía")
            val file = File(context.cacheDir, "empleado.jpg")
            FileOutputStream(file).use { it.write(bytes) }
            file
        }
    }

private suspend fun obtenerIP(): String = withContext(Dispatchers.IO) {
    try {
        val client = OkHttpClient()
        val req = Request.Builder().url("https://api.ipify.org?format=json").build()
        client.newCall(req).execute().use { res ->
            val raw = res.body?.string().orEmpty()
            val obj = JSONObject(raw)
            obj.optString("ip", "No disponible")
        }
    } catch (_: Exception) {
        "No disponible"
    }
}
