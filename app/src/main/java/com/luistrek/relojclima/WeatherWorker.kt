package com.luistrek.relojclima

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Worker
import androidx.work.WorkerParameters
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import com.google.android.gms.tasks.Tasks
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/**
 * Hace el trabajo pesado fuera del BroadcastReceiver:
 * 1) pide la ubicacion (con timeout y varios fallbacks),
 * 2) consulta Open-Meteo,
 * 3) guarda el resultado y refresca el widget.
 *
 * La URL se construye con Uri.Builder, nunca concatenando
 * "&current=" a mano: en el codigo anterior ese "&curren"
 * se interpretaba como la entidad HTML ¤ y la peticion
 * llegaba sin el parametro current, asi que Open-Meteo
 * devolvia un JSON sin "current" y la temperatura se
 * quedaba siempre en "--°".
 */
class WeatherWorker(context: Context, params: WorkerParameters) : Worker(context, params) {

    override fun doWork(): Result {
        val prefs = applicationContext.getSharedPreferences(
            ClockWeatherWidget.PREFS_NAME, Context.MODE_PRIVATE
        )

        val hasFine = ContextCompat.checkSelfPermission(
            applicationContext, Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(
            applicationContext, Manifest.permission.ACCESS_COARSE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED

        if (!hasFine && !hasCoarse) {
            prefs.edit().putString("lastCity", "Sin permiso GPS").apply()
            ClockWeatherWidget.refreshAllWidgets(applicationContext)
            return Result.success()
        }

        val location = getLocationWithFallbacks()
        if (location == null) {
            prefs.edit().putString("lastCity", "GPS sin señal").apply()
            ClockWeatherWidget.refreshAllWidgets(applicationContext)
            return Result.success()
        }

        val lat = location.latitude
        val lon = location.longitude

        // Guardar las ultimas coordenadas buenas: si la proxima vez
        // el GPS no responde, se usa esta posicion en vez de fallar.
        prefs.edit()
            .putFloat("lastLat", lat.toFloat())
            .putFloat("lastLon", lon.toFloat())
            .apply()

        try {
            val url = Uri.Builder()
                .scheme("https")
                .authority("api.open-meteo.com")
                .appendPath("v1")
                .appendPath("forecast")
                .appendQueryParameter("latitude", lat.toString())
                .appendQueryParameter("longitude", lon.toString())
                .appendQueryParameter("current", "temperature_2m,weather_code")
                .appendQueryParameter("timezone", "auto")
                .build()
                .toString()

            val conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 7000
            conn.readTimeout = 7000
            try {
                if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                    throw RuntimeException("Open-Meteo HTTP ${conn.responseCode}")
                }
                val body = conn.inputStream.bufferedReader().readText()
                val current = JSONObject(body).getJSONObject("current")
                val temp = current.getDouble("temperature_2m").roundToInt()
                val code = current.getInt("weather_code")

                var city = String.format(Locale.US, "%.2f, %.2f", lat, lon)
                try {
                    @Suppress("DEPRECATION")
                    val addresses = android.location.Geocoder(
                        applicationContext, Locale("es", "ES")
                    ).getFromLocation(lat, lon, 1)
                    if (!addresses.isNullOrEmpty()) {
                        val addr = addresses[0]
                        city = addr.locality
                            ?: addr.subAdminArea
                            ?: addr.adminArea
                            ?: city
                    }
                } catch (e: Exception) {
                    Log.w("WeatherWorker", "Geocoder fallo, uso coordenadas", e)
                }

                prefs.edit()
                    .putString("lastTemp", "${temp}°")
                    .putInt("lastWeatherCode", code)
                    .putString("lastCity", city)
                    .apply()

                ClockWeatherWidget.refreshAllWidgets(applicationContext)
                return Result.success()
            } finally {
                conn.disconnect()
            }
        } catch (e: Exception) {
            Log.e("WeatherWorker", "Error al consultar el clima", e)
            // No borrar la ultima temperatura buena: solo avisar.
            prefs.edit().putString("lastCity", "Error clima").apply()
            ClockWeatherWidget.refreshAllWidgets(applicationContext)
            return Result.success()
        }
    }

    private fun getLocationWithFallbacks(): Location? {
        // 1) Ubicacion actual, con timeout de 10 s.
        try {
            val fused = LocationServices.getFusedLocationProviderClient(applicationContext)
            val token = CancellationTokenSource()
            val current = Tasks.await(
                fused.getCurrentLocation(Priority.PRIORITY_BALANCED_POWER_ACCURACY, token.token),
                10, TimeUnit.SECONDS
            )
            if (current != null) return current
        } catch (e: Exception) {
            Log.w("WeatherWorker", "getCurrentLocation fallo", e)
        }

        // 2) Ultima ubicacion conocida del proveedor fusionado.
        try {
            val fused = LocationServices.getFusedLocationProviderClient(applicationContext)
            val last = Tasks.await(fused.lastLocation, 5, TimeUnit.SECONDS)
            if (last != null) return last
        } catch (e: Exception) {
            Log.w("WeatherWorker", "lastLocation fallo", e)
        }

        // 3) Ultima ubicacion del sistema (red / GPS / pasiva).
        getSystemFallbackLocation()?.let { return it }

        // 4) Ultimas coordenadas guardadas por el propio widget.
        val prefs = applicationContext.getSharedPreferences(
            ClockWeatherWidget.PREFS_NAME, Context.MODE_PRIVATE
        )
        val savedLat = prefs.getFloat("lastLat", 0f)
        val savedLon = prefs.getFloat("lastLon", 0f)
        if (savedLat != 0f || savedLon != 0f) {
            return Location("saved").apply {
                latitude = savedLat.toDouble()
                longitude = savedLon.toDouble()
            }
        }
        return null
    }

    private fun getSystemFallbackLocation(): Location? {
        return try {
            val lm = applicationContext.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val providers = listOf(
                LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            var best: Location? = null
            for (provider in providers) {
                if (lm.isProviderEnabled(provider) || provider == LocationManager.PASSIVE_PROVIDER) {
                    @Suppress("MissingPermission")
                    val loc = lm.getLastKnownLocation(provider)
                    if (loc != null && (best == null || loc.time > best.time)) {
                        best = loc
                    }
                }
            }
            best
        } catch (e: Exception) {
            Log.w("WeatherWorker", "Fallback del sistema fallo", e)
            null
        }
    }
}
