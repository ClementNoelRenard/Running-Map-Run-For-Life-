package com.example.zombie_map.export

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.annotation.StringRes
import androidx.core.net.toUri
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.metadata.Device
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.example.zombie_map.R
import com.example.zombie_map.game.LatLon
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/** Une course terminée, prête à être exportée. */
data class RunSummary(
    val title: String,
    val startMs: Long,
    val endMs: Long,
    val distanceMeters: Double,
    val points: List<LatLon>,
    val timesMs: List<Long>,
)

/**
 * Enregistre une course dans Santé Connect (l'appli Santé d'Android) : séance « course à pied »,
 * distance et tracé GPS. Les autorisations ne sont demandées qu'au premier export.
 *
 * À créer pendant l'initialisation de l'activité (avant qu'elle ne démarre).
 */
class HealthConnectExporter(
    private val activity: ComponentActivity,
    private val onMessage: (Int) -> Unit,
) {
    private val scope = MainScope()
    private var pending: RunSummary? = null

    private val required = setOf(
        HealthPermission.getWritePermission(ExerciseSessionRecord::class),
        HealthPermission.getWritePermission(DistanceRecord::class),
    )
    /** Facultative : sans elle, la séance est enregistrée sans le tracé. */
    private val routePermission = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE

    private val permissionRequest = activity.registerForActivityResult(
        PermissionController.createRequestPermissionResultContract()
    ) { granted ->
        val run = pending ?: return@registerForActivityResult
        pending = null
        if (granted.containsAll(required)) write(run, includeRoute = routePermission in granted)
        else message(R.string.health_denied)
    }

    init {
        activity.lifecycle.addObserver(LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) scope.cancel()
        })
    }

    fun export(run: RunSummary) {
        when (HealthConnectClient.getSdkStatus(activity)) {
            HealthConnectClient.SDK_AVAILABLE -> Unit
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED -> {
                openStore()
                return
            }
            else -> {
                message(R.string.health_unavailable)
                return
            }
        }
        scope.launch {
            val granted = try {
                client().permissionController.getGrantedPermissions()
            } catch (e: Exception) {
                message(R.string.health_failed)
                return@launch
            }
            if (granted.containsAll(required)) {
                write(run, includeRoute = routePermission in granted)
            } else {
                pending = run
                permissionRequest.launch(required + routePermission)
            }
        }
    }

    private fun client() = HealthConnectClient.getOrCreate(activity)

    private fun write(run: RunSummary, includeRoute: Boolean) {
        scope.launch {
            try {
                client().insertRecords(records(run, includeRoute))
                message(R.string.health_saved)
            } catch (e: Exception) {
                message(R.string.health_failed)
            }
        }
    }

    private fun records(run: RunSummary, includeRoute: Boolean): List<Record> {
        val start = Instant.ofEpochMilli(run.startMs)
        val end = Instant.ofEpochMilli(maxOf(run.endMs, run.startMs + 1_000))
        val offset = ZoneId.systemDefault().rules.getOffset(start)
        val device = Device(Device.TYPE_PHONE, Build.MANUFACTURER, Build.MODEL)
        val route = if (includeRoute) routeOf(run, start, end) else null
        // Identifiants stables : exporter deux fois la même course la remplace au lieu de la dupliquer
        val sessionMeta = Metadata.activelyRecorded(device, "runningmap-session-${run.startMs}", 1)
        val distanceMeta = Metadata.activelyRecorded(device, "runningmap-distance-${run.startMs}", 1)

        val session = if (route != null) {
            ExerciseSessionRecord(
                start, offset, end, offset, sessionMeta,
                ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, run.title, null, emptyList(), emptyList(), route, null,
            )
        } else {
            ExerciseSessionRecord(
                start, offset, end, offset, sessionMeta,
                ExerciseSessionRecord.EXERCISE_TYPE_RUNNING, run.title, null,
            )
        }
        val records = mutableListOf<Record>(session)
        if (run.distanceMeters > 0) {
            records += DistanceRecord(start, offset, end, offset, Length.meters(run.distanceMeters), distanceMeta)
        }
        return records
    }

    /** Points datés compris dans la séance (au moins deux), sinon pas de tracé. */
    private fun routeOf(run: RunSummary, start: Instant, end: Instant): ExerciseRoute? {
        val locations = run.points.indices.mapNotNull { i ->
            val time = run.timesMs.getOrNull(i)?.takeIf { it > 0 }?.let { Instant.ofEpochMilli(it) } ?: return@mapNotNull null
            if (time < start || time > end) return@mapNotNull null
            ExerciseRoute.Location(time, run.points[i].lat, run.points[i].lon)
        }
        return if (locations.size >= 2) ExerciseRoute(locations) else null
    }

    /** Santé Connect doit être installé ou mis à jour (Android 13 et moins). */
    private fun openStore() {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setPackage("com.android.vending")
            data = "market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding".toUri()
            putExtra("overlay", true)
            putExtra("callerId", activity.packageName)
        }
        try {
            activity.startActivity(intent)
        } catch (e: ActivityNotFoundException) {
            message(R.string.health_unavailable)
        }
    }

    private fun message(@StringRes text: Int) = onMessage(text)
}
