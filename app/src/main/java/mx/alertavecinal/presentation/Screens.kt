package mx.alertavecinal.presentation

import android.Manifest
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts as Contracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import mx.alertavecinal.data.Photos
import mx.alertavecinal.domain.*
import java.io.File

@Composable
fun AlertaScreen(model: IncidentViewModel, photos: Photos) {
    val state by model.state.collectAsStateWithLifecycle()
    val message by model.message.collectAsStateWithLifecycle()
    val busy by model.busy.collectAsStateWithLifecycle()
    val community = state as? UiState.Community
    val dark = when (community?.preferences?.theme) {
        Theme.LIGHT -> false
        Theme.DARK -> true
        else -> isSystemInDarkTheme()
    }
    val snack = remember { SnackbarHostState() }
    LaunchedEffect(message) {
        message?.let { snack.showSnackbar(it); model.clearMessage() }
    }
    MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = Color(0xFF8CDBBC))
        else lightColorScheme(primary = Color(0xFF00664E))) {
        Scaffold(snackbarHost = { SnackbarHost(snack) }) { padding ->
            Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = 16.dp)) {
                Text("AlertaVecinal", style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(vertical = 12.dp))
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                when (val current = state) {
                    UiState.Loading -> CircularProgressIndicator()
                    UiState.SignedOut -> Login(busy, model::onEvent)
                    is UiState.Community -> key(current.user) {
                        Community(current, busy, photos, model::onEvent, snack)
                    }
                }
            }
        }
    }
}

@Composable
private fun Login(busy: Boolean, dispatch: (UiEvent) -> Unit) {
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Reportes ciudadanos", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(email, { email = it }, label = { Text("Correo") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
        OutlinedTextField(password, { password = it }, label = { Text("Contraseña") }, singleLine = true,
            modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
        Button({ dispatch(UiEvent.Authenticate(email, password, false)) }, enabled = !busy,
            modifier = Modifier.fillMaxWidth()) { Text("Iniciar sesión") }
        OutlinedButton({ dispatch(UiEvent.Authenticate(email, password, true)) }, enabled = !busy,
            modifier = Modifier.fillMaxWidth()) { Text("Crear cuenta") }
    }
}

private enum class Destination(val title: String) { MAP("Mapa"), CREATE("Reportar"), SETTINGS("Ajustes") }

@Composable
private fun Community(
    state: UiState.Community,
    busy: Boolean,
    photos: Photos,
    dispatch: (UiEvent) -> Unit,
    snack: SnackbarHostState
) {
    var page by rememberSaveable { mutableStateOf(Destination.MAP) }
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val notify: (String) -> Unit = { scope.launch { snack.showSnackbar(it) } }
    val location = rememberLauncherForActivityResult(Contracts.RequestMultiplePermissions()) { granted ->
        if (granted.values.any { it }) dispatch(UiEvent.Locate)
        else notify("Activa el permiso de ubicación para usar el GPS.")
    }
    val locate: () -> Unit = {
        location.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = page.ordinal) {
            Destination.entries.forEach { destination ->
                Tab(page == destination, { selected = null; page = destination }, text = { Text(destination.title) })
            }
        }
        Spacer(Modifier.height(12.dp))
        val incident = state.reports.find { it.id == selected }
        when {
            incident != null -> Detail(state.user, incident, busy, photos, { selected = null }, dispatch)
            page == Destination.CREATE -> ReportForm(state.coordinates, busy, photos, locate, notify) { draft ->
                dispatch(UiEvent.Submit(draft) { page = Destination.MAP })
            }
            page == Destination.SETTINGS -> Settings(state.preferences, busy, dispatch)
            else -> {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(locate, enabled = !busy) { Text("Mi ubicación") }
                    OutlinedButton({ dispatch(UiEvent.Refresh) }, enabled = !busy) { Text("Actualizar") }
                }
                Text(if (state.coordinates == null) "Reportes en caché · Usa Mi ubicación para buscar cerca"
                    else "${state.reports.size} reportes · Radio de ${state.preferences.radiusKm} km",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(vertical = 6.dp))
                IncidentMap(state.coordinates, state.reports, { selected = it }, notify,
                    Modifier.fillMaxWidth().weight(1f))
                LazyColumn(Modifier.weight(0.65f).fillMaxWidth()) {
                    items(state.reports, key = { it.id }) { report ->
                        TextButton({ selected = report.id }, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth()) {
                                Text(report.title)
                                Text("${report.category.title} · ${report.status.title}" +
                                    if (report.pendingSync) " · Por sincronizar" else "",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ReportForm(
    position: Coordinates?, busy: Boolean, photos: Photos, locate: () -> Unit,
    notify: (String) -> Unit, submit: (ReportDraft) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    var category by rememberSaveable { mutableStateOf(Category.ROAD) }
    var photo by rememberSaveable { mutableStateOf("") }
    var capture by rememberSaveable { mutableStateOf<String?>(null) }
    var processing by remember { mutableStateOf(false) }

    fun prepare(uri: Uri, temporary: File? = null) {
        processing = true
        scope.launch {
            try {
                photo = photos.prepare(uri)
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                notify("No se pudo preparar la fotografía.")
            } finally {
                temporary?.delete()
                processing = false
            }
        }
    }

    val camera = rememberLauncherForActivityResult(Contracts.TakePicture()) { success ->
        capture?.let {
            val file = File(it)
            if (success) prepare(FileProvider.getUriForFile(context, "${context.packageName}.photos", file), file)
            else file.delete()
        }
        capture = null
    }
    val permission = rememberLauncherForActivityResult(Contracts.RequestPermission()) { granted ->
        if (granted) {
            val directory = File(context.cacheDir, "capture").apply { mkdirs() }
            val file = File.createTempFile("camera-", ".jpg", directory)
            capture = file.path
            try {
                camera.launch(FileProvider.getUriForFile(context, "${context.packageName}.photos", file))
            } catch (_: android.content.ActivityNotFoundException) {
                file.delete()
                capture = null
                notify("No hay una aplicación de cámara disponible.")
            }
        } else notify("Concede permiso de cámara o usa la galería.")
    }
    val gallery = rememberLauncherForActivityResult(Contracts.PickVisualMedia()) { uri -> uri?.let { prepare(it) } }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Nuevo reporte", style = MaterialTheme.typography.titleLarge)
        OutlinedTextField(title, { title = it }, label = { Text("Título") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(description, { description = it }, label = { Text("Descripción") },
            minLines = 3, modifier = Modifier.fillMaxWidth())
        Choice(category.title, Category.entries, Category::title) { category = it }
        OutlinedButton(locate, enabled = !busy) { Text(if (position == null) "Obtener coordenadas GPS" else "Actualizar ubicación") }
        position?.let { Text("%.5f, %.5f".format(it.latitude, it.longitude)) }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ permission.launch(Manifest.permission.CAMERA) }, enabled = !processing) { Text("Cámara") }
            OutlinedButton({ gallery.launch(PickVisualMediaRequest(Contracts.PickVisualMedia.ImageOnly)) },
                enabled = !processing) { Text("Galería") }
        }
        if (processing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (photo.isNotBlank()) Evidence(photo, photos)
        Button({
            position?.let { submit(ReportDraft(title, description, category, it, photo)) }
        }, enabled = position != null && photo.isNotBlank() && !busy && !processing,
            modifier = Modifier.fillMaxWidth()) { Text("Guardar reporte") }
    }
}

@Composable
private fun Detail(
    user: String, report: IncidentReport, busy: Boolean, photos: Photos,
    back: () -> Unit, dispatch: (UiEvent) -> Unit
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(back) { Text("Volver al mapa") }
        Text(report.title, style = MaterialTheme.typography.headlineSmall)
        Text("${report.category.title} · ${report.status.title}")
        Text(report.description)
        Evidence(report.photo, photos)
        Text("${report.votes} confirmaciones")
        if (report.pendingSync) {
            Text("Guardado en el dispositivo · pendiente de sincronizar")
        } else {
            Button({ dispatch(UiEvent.Vote(report.id)) }, enabled = !busy) { Text("Confirmar incidencia") }
            if (report.author == user && !busy) {
                Choice("Estado: ${report.status.title}", Status.entries, Status::title) {
                    dispatch(UiEvent.ChangeStatus(report.id, it))
                }
            }
        }
    }
}

@Composable
private fun Evidence(path: String, photos: Photos) {
    val image by produceState<Bitmap?>(null, path) {
        value = null
        try {
            value = photos.load(path)
        } catch (_: java.io.IOException) {
            // A cloud image may be unavailable offline.
        } catch (_: IllegalStateException) {
            // The session may have expired.
        }
    }
    image?.let { Image(it.asImageBitmap(), "Fotografía del reporte",
        Modifier.fillMaxWidth().heightIn(max = 250.dp)) }
}

@Composable
private fun Settings(value: UserPreferences, busy: Boolean, dispatch: (UiEvent) -> Unit) {
    var radius by rememberSaveable(value.radiusKm) { mutableIntStateOf(value.radiusKm) }
    var categories by remember(value.categories) { mutableStateOf(value.categories) }
    var theme by rememberSaveable(value.theme) { mutableStateOf(value.theme) }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
        Text("Radio de búsqueda · $radius km")
        Slider(radius.toFloat(), { radius = it.toInt() }, valueRange = 1f..50f, steps = 48)
        Text("Categorías visibles", style = MaterialTheme.typography.titleMedium)
        Category.entries.forEach { category ->
            Row {
                Checkbox(category in categories, {
                    categories = if (it) categories + category else categories - category
                })
                Text(category.title, modifier = Modifier.padding(top = 13.dp))
            }
        }
        Choice("Tema: ${theme.title}", Theme.entries, Theme::title) { theme = it }
        Button({ dispatch(UiEvent.SavePreferences(UserPreferences(radius, categories, theme))) },
            enabled = !busy) { Text("Guardar ajustes") }
        TextButton({ dispatch(UiEvent.SignOut) }, enabled = !busy) { Text("Cerrar sesión") }
    }
}

@Composable
private fun <T> Choice(label: String, values: List<T>, name: (T) -> String, choose: (T) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton({ expanded = true }) { Text(label) }
        DropdownMenu(expanded, { expanded = false }) {
            values.forEach { item ->
                DropdownMenuItem(text = { Text(name(item)) }, onClick = { expanded = false; choose(item) })
            }
        }
    }
}
