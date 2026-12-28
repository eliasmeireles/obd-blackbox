package io.github.eliasmeireles.obdblackbox.data.fuel

import android.content.Context
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustment
import io.github.eliasmeireles.obdblackbox.domain.fuel.FuelAdjustmentStore
import io.github.eliasmeireles.obdblackbox.domain.fuel.TankFuel
import io.github.eliasmeireles.obdblackbox.domain.fuel.TankUsage
import org.json.JSONObject

/** Keeps one adjustment, valid only for the engine and fuel ([vehicleKey]) it was learned with. */
class PreferencesFuelAdjustmentStore(context: Context, private val vehicleKey: String) : FuelAdjustmentStore {
    private val preferences = context.getSharedPreferences("fuel_adjustment", Context.MODE_PRIVATE)

    override fun load(): FuelAdjustment =
        if (preferences.getString(VEHICLE_KEY, null) == vehicleKey) FuelAdjustmentJson.decode(preferences.getString(ADJUSTMENT_KEY, null)) else FuelAdjustment()

    override fun save(adjustment: FuelAdjustment) {
        preferences.edit().putString(VEHICLE_KEY, vehicleKey).putString(ADJUSTMENT_KEY, FuelAdjustmentJson.encode(adjustment).toString()).apply()
    }

    private companion object {
        const val VEHICLE_KEY = "vehicle"
        const val ADJUSTMENT_KEY = "adjustment"
    }
}

internal object FuelAdjustmentJson {
    fun encode(value: FuelAdjustment): JSONObject = JSONObject().put("tank", value.tank.name).put("factor", value.factor)
        .putOpt("since_full", value.sinceFull?.let { JSONObject().put("km", it.distanceKm).put("estimated_l", it.estimatedL).put("added_l", it.addedL) })
        .putOpt("previous", value.previous?.let(::encode))

    /** Damaged or missing data means no adjustment. */
    fun decode(json: String?): FuelAdjustment = runCatching { decode(JSONObject(json.orEmpty())) }.getOrDefault(FuelAdjustment())

    private fun decode(json: JSONObject): FuelAdjustment = FuelAdjustment(
        tank = TankFuel.valueOf(json.getString("tank")),
        factor = json.getDouble("factor").also { require(it.isFinite() && it > 0) },
        sinceFull = json.optJSONObject("since_full")?.let { TankUsage(it.getDouble("km"), it.getDouble("estimated_l"), it.getDouble("added_l")) },
        previous = json.optJSONObject("previous")?.let(::decode),
    )
}
