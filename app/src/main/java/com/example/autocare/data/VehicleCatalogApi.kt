package com.example.autocare.data

import android.content.Context
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal class VehicleCatalogApi(context: Context) {
    private val cache = context.getSharedPreferences("vehicle_catalog", Context.MODE_PRIVATE)

    fun cachedMakes(): Map<String, Int> = makes(cachedRows("makes"))

    fun cachedModels(makeId: Int): List<String> = models(cachedRows("models_$makeId"))

    suspend fun loadMakes(): Map<String, Int> =
        makes(loadRows("makes", "GetMakesForVehicleType/car"))

    suspend fun loadModels(makeId: Int): List<String> =
        models(loadRows("models_$makeId", "GetModelsForMakeId/$makeId"))

    private fun makes(rows: JSONArray): Map<String, Int> = buildMap {
        for (index in 0 until rows.length()) {
            val row = rows.optJSONObject(index) ?: continue
            val name = row.optString("MakeName").trim()
            val id = row.optInt("MakeId")
            if (name.isNotEmpty() && id > 0) put(name, id)
        }
    }

    private fun models(rows: JSONArray): List<String> = buildList {
        for (index in 0 until rows.length()) {
            val name = rows.optJSONObject(index)?.optString("Model_Name")?.trim().orEmpty()
            if (name.isNotEmpty()) add(name)
        }
    }

    private fun cachedRows(key: String): JSONArray = try {
        JSONArray(cache.getString(key, null) ?: "[]")
    } catch (_: JSONException) {
        JSONArray()
    }

    private suspend fun loadRows(key: String, endpoint: String): JSONArray = withContext(Dispatchers.IO) {
        val cached = cachedRows(key)
        val age = System.currentTimeMillis() - cache.getLong("${key}_updated", 0)
        if (cached.length() > 0 && age in 0 until CACHE_LIFETIME_MS) return@withContext cached

        try {
            val connection = URL("https://vpic.nhtsa.dot.gov/api/vehicles/$endpoint?format=json")
                .openConnection() as HttpURLConnection
            val rows = try {
                connection.connectTimeout = 5_000
                connection.readTimeout = 5_000
                connection.inputStream.bufferedReader(Charsets.UTF_8).use {
                    JSONObject(it.readText()).getJSONArray("Results")
                }
            } finally {
                connection.disconnect()
            }
            if (rows.length() == 0) return@withContext cached
            cache.edit()
                .putString(key, rows.toString())
                .putLong("${key}_updated", System.currentTimeMillis())
                .apply()
            rows
        } catch (_: IOException) {
            cached
        } catch (_: JSONException) {
            cached
        }
    }

    private companion object {
        const val CACHE_LIFETIME_MS = 7L * 24 * 60 * 60 * 1000
    }
}
