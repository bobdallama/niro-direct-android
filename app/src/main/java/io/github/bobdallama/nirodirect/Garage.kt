package io.github.bobdallama.nirodirect

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** A car as people see it. [slot] is this app's own number for it, so widgets and settings never hold Kia's ID. */
data class Car(val slot: Int, val name: String, val detail: String)

/** The color of the car picture. [dark] ones get some light behind them on a dark screen. */
enum class CarColor(val label: String, val picture: Int, val dark: Boolean = false) {
    WHITE("Snow White Pearl", R.drawable.car), BLACK("Aurora Black Pearl", R.drawable.car_black, dark = true), GRAPHITE("Graphite Gray", R.drawable.car_graphite, dark = true),
    STEEL("Steel Gray", R.drawable.car_steel), BLUE("Gravity Blue", R.drawable.car_blue), RED("Runway Red", R.drawable.car_red);

    companion object {
        private const val KEY = "carColor"
        fun of(p: SharedPreferences, slot: Int) = entries.firstOrNull { it.name == p.getString(KEY + forSlot(slot), null) } ?: WHITE
        fun save(p: SharedPreferences, slot: Int, c: CarColor) = p.edit().putString(KEY + forSlot(slot), c.name).apply()
    }
}

/** The chosen car is not on the account any more. The app never falls back to another one. */
internal class CarGoneException(name: String) : KiaException("Kia no longer lists $name on this account. Choose another car at the top.")

/** What a region's car list says about one car. [id] stays the same, and [key] can change with every session. */
internal class Listed(val id: String, val key: String, val name: String, val model: String, val year: String, val electric: Boolean)

/** The cars on the account, saved with the login. */
internal class Garage(private val store: Store) {
    class Entry(val slot: Int, val id: String, val key: String, val name: String, val model: String, val year: String, val electric: Boolean, val listed: Boolean)

    /** With the person's own names in place of Kia's. */
    private fun entries(): List<Entry> = runCatching {
        val a = JSONArray(store.get(Keys.CARS) ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }
            .map { Entry(it.getInt("slot"), it.getString("id"), it.getString("key"), store.get(OWN + it.getInt("slot")) ?: it.getString("name"), it.getString("model"), it.getString("year"), it.getBoolean("electric"), it.getBoolean("listed")) }
    }.getOrDefault(emptyList())

    /** Keeps the Niro EVs. Without one, it keeps a single car, as before there was a choice. */
    fun update(all: List<Listed>) {
        var now = all.filter { it.electric && it.model.contains("niro", ignoreCase = true) }
            .ifEmpty { listOf(all.firstOrNull { it.electric } ?: all.firstOrNull() ?: throw KiaException("No vehicles found on this Kia account")) }
        // Without an ID of its own, a car can't be told from the others later.
        if (now.any { it.id.isEmpty() } || now.distinctBy { it.id }.size < now.size) now = now.take(1)
        val old = entries()
        val same = old.size == 1 && now.size == 1 // one car before and one now: nothing to mix up
        var next = (old.maxOfOrNull { it.slot } ?: -1) + 1
        val fresh = now.map { c ->
            val slot = (if (same) old[0] else old.firstOrNull { it.id == c.id && c.id.isNotEmpty() })?.slot ?: next++
            Entry(slot, c.id, c.key, c.name, c.model, c.year, c.electric, true)
        }
        val gone = old.filter { o -> fresh.none { it.slot == o.slot } }.map { Entry(it.slot, it.id, "", it.name, it.model, it.year, it.electric, false) }
        store.set(Keys.CARS, JSONArray((fresh + gone).map {
            JSONObject().put("slot", it.slot).put("id", it.id).put("key", it.key).put("name", it.name).put("model", it.model).put("year", it.year).put("electric", it.electric).put("listed", it.listed)
        }).toString())
        store.set(Keys.CAR, "listed") // until the next session
    }

    /** False when the list has to be read again, because the session changed or an older version saved it. */
    val current get() = store.get(Keys.CAR) != null && store.get(Keys.CARS) != null

    fun find(slot: Int): Entry? = entries().firstOrNull { it.slot == slot }?.takeIf { it.listed }
    fun get(slot: Int): Entry = find(slot) ?: throw CarGoneException(name(slot))

    fun cars(): List<Car> {
        val all = entries().filter { it.listed }.sortedBy { it.slot }
        return all.map { e ->
            val twins = all.filter { it.name == e.name }
            val name = when { twins.size == 1 -> e.name; e.year.isNotEmpty() && twins.count { it.year == e.year } == 1 -> "${e.name} (${e.year})"; else -> "${e.name} ${e.slot + 1}" }
            Car(e.slot, name.ifEmpty { "My Niro" }, "${e.year} ${e.model}".trim())
        }
    }

    fun rename(slot: Int, name: String) = store.set(OWN + slot, name.trim().take(24).ifEmpty { null })

    fun name(slot: Int): String = cars().firstOrNull { it.slot == slot }?.name ?: entries().firstOrNull { it.slot == slot }?.name?.takeIf { it.isNotEmpty() }
        ?: store.get(OWN + slot)
        ?: store.get(Keys.NAME)?.takeIf { it.isNotEmpty() } ?: "My Niro"

    /** The saved cars belong to one login. Another login starts over. */
    fun signingIn(region: Region, user: String) {
        val owner = "${region.name} $user"
        if (store.get(Keys.OWNER).let { it != null && it != owner }) { entries().forEach { store.set("fresh${it.slot}", null); store.set(OWN + it.slot, null) }; store.set(Keys.CARS, null); store.set(Keys.CHOSEN, null) }
        store.set(Keys.OWNER, owner)
    }

    fun chosen() = store.get(Keys.CHOSEN)?.toIntOrNull() ?: 0

    private companion object { const val OWN = "ownName" }
}
