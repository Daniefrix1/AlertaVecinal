package mx.alertavecinal.presentation

import android.graphics.Color
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import mx.alertavecinal.BuildConfig
import mx.alertavecinal.domain.*
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.*
import org.maplibre.android.style.expressions.Expression.*
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.*

private const val SOURCE = "incident-source"
private const val LAYER = "incident-markers"
private const val EMPTY_STYLE = """{"version":8,"sources":{},"layers":[{"id":"background","type":"background","paint":{"background-color":"#e7eee8"}}]}"""

@Composable
fun IncidentMap(
    center: Coordinates?, reports: List<IncidentReport>, select: (String) -> Unit,
    notify: (String) -> Unit, modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember(context) { MapView(context).apply { onCreate(null) } }
    var map by remember { mutableStateOf<MapLibreMap?>(null) }
    var style by remember { mutableStateOf<Style?>(null) }
    val click by rememberUpdatedState(select)

    DisposableEffect(mapView, lifecycle) {
        val listener = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(listener)
        onDispose {
            lifecycle.removeObserver(listener)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { ready ->
            val url = BuildConfig.MAP_STYLE_URL
            val builder = if (url.isBlank()) Style.Builder().fromJson(EMPTY_STYLE) else Style.Builder().fromUri(url)
            ready.setStyle(builder) { loaded ->
                loaded.addSource(GeoJsonSource(SOURCE))
                loaded.addLayer(CircleLayer(LAYER, SOURCE).withProperties(
                    circleRadius(8f),
                    circleColor(match(get("category"), color(Color.DKGRAY),
                        stop("ROAD", color(Color.rgb(176, 60, 44))),
                        stop("LIGHT", color(Color.rgb(144, 98, 5))),
                        stop("WASTE", color(Color.rgb(103, 60, 154))),
                        stop("WATER", color(Color.rgb(0, 100, 177))))),
                    circleStrokeWidth(3f),
                    circleStrokeColor(match(get("status"), color(Color.WHITE),
                        stop("REVIEW", color(Color.rgb(233, 165, 40))),
                        stop("RESOLVED", color(Color.rgb(43, 177, 105)))))
                ))
                style = loaded
            }
            ready.addOnMapClickListener { coordinate ->
                val hit = ready.queryRenderedFeatures(ready.projection.toScreenLocation(coordinate), LAYER).firstOrNull()
                hit?.getStringProperty("id")?.let(click)
                hit != null
            }
            map = ready
        }
    }

    val target = center ?: reports.firstOrNull()?.coordinates
    LaunchedEffect(map, target) {
        target?.let { map?.moveCamera(CameraUpdateFactory.newLatLngZoom(LatLng(it.latitude, it.longitude), 13.0)) }
    }
    LaunchedEffect(style, reports) {
        val features = reports.map {
            Feature.fromGeometry(Point.fromLngLat(it.coordinates.longitude, it.coordinates.latitude)).apply {
                addStringProperty("id", it.id)
                addStringProperty("category", it.category.name)
                addStringProperty("status", it.status.name)
            }
        }
        style?.getSourceAs<GeoJsonSource>(SOURCE)?.setGeoJson(FeatureCollection.fromFeatures(features))
    }
    Column(modifier) {
        AndroidView(factory = { mapView }, Modifier.fillMaxWidth().weight(1f))
        if (BuildConfig.MAP_STYLE_URL.isBlank()) {
            Text("Mapa base sin configurar", style = MaterialTheme.typography.labelSmall)
        } else {
            TextButton({
                val bounds = map?.projection?.visibleRegion?.latLngBounds ?: return@TextButton
                if (bounds.latitudeSpan > 0.18 || bounds.longitudeSpan > 0.18) {
                    notify("Acerca el mapa para descargar una zona más pequeña.")
                    return@TextButton
                }
                saveArea(mapView, bounds, notify)
            }, enabled = map != null) { Text("Guardar zona sin conexión") }
        }
    }
}

private fun saveArea(view: MapView, bounds: LatLngBounds, notify: (String) -> Unit) {
    if (!MapDownloads.start()) {
        notify("Ya hay una zona en descarga.")
        return
    }
    val definition = OfflineTilePyramidRegionDefinition(BuildConfig.MAP_STYLE_URL, bounds,
        10.0, 14.0, view.resources.displayMetrics.density)
    OfflineManager.getInstance(view.context).createOfflineRegion(definition, byteArrayOf(),
        object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(region: OfflineRegion) {
                region.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        if (status.isComplete) {
                            region.setObserver(null); MapDownloads.finish()
                            notify("Zona guardada para uso sin conexión.")
                        }
                    }
                    override fun onError(error: OfflineRegionError) {
                        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                        region.setObserver(null); MapDownloads.finish()
                        notify("No se pudo descargar la zona.")
                    }
                    override fun mapboxTileCountLimitExceeded(limit: Long) {
                        region.setDownloadState(OfflineRegion.STATE_INACTIVE)
                        region.setObserver(null); MapDownloads.finish()
                        notify("Se alcanzó el límite de teselas.")
                    }
                })
                region.setDownloadState(OfflineRegion.STATE_ACTIVE)
                notify("Descargando la zona visible.")
            }
            override fun onError(error: String) {
                MapDownloads.finish()
                notify("No se pudo guardar la zona.")
            }
        })
}
