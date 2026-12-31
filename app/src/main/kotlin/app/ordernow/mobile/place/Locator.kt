package app.ordernow.mobile.place

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import app.ordernow.core.place.Place
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

private const val WAIT_MS = 8_000L

/** 지금 있는 곳을 한 번 묻는다. 저장하지도 따라다니지도 않는다 */
class Locator(private val context: Context) {
    val allowed get() = listOf(ACCESS_FINE_LOCATION, ACCESS_COARSE_LOCATION).any {
        ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
    }

    suspend fun here(): Place? {
        val manager = context.getSystemService(LocationManager::class.java)
        if (!allowed || !LocationManagerCompat.isLocationEnabled(manager)) return null
        val provider = listOfNotNull(
            LocationManager.FUSED_PROVIDER.takeIf { Build.VERSION.SDK_INT >= 31 },
            LocationManager.NETWORK_PROVIDER,
            LocationManager.GPS_PROVIDER,
        ).firstOrNull(manager::isProviderEnabled) ?: return null
        val now = withTimeoutOrNull(WAIT_MS) { manager.current(provider) } ?: return null
        return Place(now.latitude, now.longitude, now.accuracy)
    }

    @SuppressLint("MissingPermission")
    private suspend fun LocationManager.current(provider: String): Location? = suspendCancellableCoroutine { cont ->
        val cancel = CancellationSignal()
        cont.invokeOnCancellation { cancel.cancel() }
        LocationManagerCompat.getCurrentLocation(this, provider, cancel, ContextCompat.getMainExecutor(context)) { cont.resume(it) }
    }
}
