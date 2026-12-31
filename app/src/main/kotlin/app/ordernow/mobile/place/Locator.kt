package app.ordernow.mobile.place

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.ACCESS_FINE_LOCATION
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.location.LocationRequest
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
        val now = withTimeoutOrNull(WAIT_MS) { manager.current() } ?: return null
        return Place(now.latitude, now.longitude, now.accuracy)
    }

    /** 매장을 가리려면 100 m 보다 정확해야 한다. 보통 요청은 위성을 켜지 않아 모자랄 수 있다 */
    @SuppressLint("MissingPermission")
    private suspend fun LocationManager.current(): Location? = suspendCancellableCoroutine { cont ->
        val cancel = CancellationSignal()
        val executor = ContextCompat.getMainExecutor(context)
        cont.invokeOnCancellation { cancel.cancel() }
        if (Build.VERSION.SDK_INT >= 31) {
            val exact = LocationRequest.Builder(0).setQuality(LocationRequest.QUALITY_HIGH_ACCURACY).setDurationMillis(WAIT_MS).build()
            getCurrentLocation(LocationManager.FUSED_PROVIDER, exact, cancel, executor) { cont.resume(it) }
        } else {
            val provider = if (isProviderEnabled(LocationManager.NETWORK_PROVIDER)) LocationManager.NETWORK_PROVIDER else LocationManager.GPS_PROVIDER
            LocationManagerCompat.getCurrentLocation(this, provider, cancel, executor) { cont.resume(it) }
        }
    }
}
