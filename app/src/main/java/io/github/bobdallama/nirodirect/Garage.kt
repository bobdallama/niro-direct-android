package io.github.bobdallama.nirodirect

import org.json.JSONArray
import org.json.JSONObject

/** A car as people see it. [slot] is this app's own number for it, so widgets and settings never hold Kia's ID. */
data class Car(val slot: Int, val name: String, val detail: String, val year: Int? = null, /** Kia's name for the color. */ val paint: String = "", val model: Model = Model.NIRO, val trim: String = "")

/** The chosen car is not on the account any more. The app never falls back to another one. */
internal class CarGoneException(name: String) : KiaException("Kia no longer lists $name on this account. Choose another car at the top.")

/** What a region's car list says about one car. [id] stays the same, and [key] can change with every session. */
internal class Listed(val id: String, val key: String, val name: String, val model: String, val year: String, val electric: Boolean, val paint: String = "", val trim: String = "")

/** The cars on the account, saved with the login. */
internal class Garage(private val store: Store) {
    class Entry(val slot: Int, val id: String, val key: String, val name: String, val model: String, val year: String, val electric: Boolean, val listed: Boolean, val paint: String, val trim: String)

    /** With the person's own names in place of Kia's. */
    private fun entries(): List<Entry> = runCatching {
        val a = JSONArray(store.get(Keys.CARS) ?: return emptyList())
        (0 until a.length()).map { a.getJSONObject(it) }
            .map { Entry(it.getInt("slot"), it.getString("id"), it.getString("key"), store.get(OWN + it.getInt("slot")) ?: it.getString("name"), it.getString("model"), it.getString("year"), it.getBoolean("electric"), it.getBoolean("listed"), it.optString("paint"), it.optString("trim")) }
    }.getOrDefault(emptyList())

    /** Keeps the electric cars that the app knows. Without one, it keeps a single car, as before there was a choice. */
    fun update(all: List<Listed>) {
        var now = all.filter { it.electric && Model.of(it.model) != null }
            .ifEmpty { listOf(all.firstOrNull { it.electric } ?: all.firstOrNull() ?: throw KiaException("No vehicles found on this Kia account")) }
        // Without an ID of its own, a car can't be told from the others later.
        if (now.any { it.id.isEmpty() } || now.distinctBy { it.id }.size < now.size) now = now.take(1)
        val old = entries()
        val same = old.size == 1 && now.size == 1 // one car before and one now: nothing to mix up
        var next = (old.maxOfOrNull { it.slot } ?: -1) + 1
        val fresh = now.map { c ->
            val was = if (same) old[0] else old.firstOrNull { it.id == c.id && c.id.isNotEmpty() }
            Entry(was?.slot ?: next++, c.id, c.key, c.name, c.model, c.year, c.electric, true, c.paint, c.trim.ifEmpty { was?.trim?.takeIf { was.id == c.id }.orEmpty() })
        }
        val gone = old.filter { o -> fresh.none { it.slot == o.slot } }.map { Entry(it.slot, it.id, "", it.name, it.model, it.year, it.electric, false, it.paint, it.trim) }
        save(fresh + gone)
        store.set(Keys.CAR, "listed") // until the next session
    }

    private fun save(all: List<Entry>) = store.set(Keys.CARS, JSONArray(all.map {
        JSONObject().put("slot", it.slot).put("id", it.id).put("key", it.key).put("name", it.name).put("model", it.model).put("year", it.year).put("electric", it.electric).put("listed", it.listed).put("paint", it.paint).put("trim", it.trim)
    }).toString())

    /** Kia can leave the trim out of the list and send it with the status. */
    fun learnTrim(slot: Int, trim: String) {
        if (trim.isEmpty() || find(slot)?.trim == trim) return
        // Kia's own names, because [entries] has the person's in their place.
        val a = runCatching { JSONArray(store.get(Keys.CARS)) }.getOrNull() ?: return
        (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optInt("slot") == slot }?.put("trim", trim)
        store.set(Keys.CARS, a.toString())
    }

    fun model(slot: Int): Model = Model.of(get(slot).model) ?: Model.NIRO

    /** False when the list has to be read again, because the session changed or an older version saved it. */
    val current get() = store.get(Keys.CAR) != null && store.get(Keys.CARS)?.contains("\"trim\"") == true // which 0.7 beta 2 added, with the EV3, EV6 and EV9

    fun find(slot: Int): Entry? = entries().firstOrNull { it.slot == slot }?.takeIf { it.listed }
    fun get(slot: Int): Entry = find(slot) ?: throw CarGoneException(name(slot))

    fun cars(): List<Car> {
        val all = entries().filter { it.listed }.sortedBy { it.slot }
        return all.map { e ->
            val twins = all.filter { it.name == e.name }
            val name = when { twins.size == 1 -> e.name; e.year.isNotEmpty() && twins.count { it.year == e.year } == 1 -> "${e.name} (${e.year})"; else -> "${e.name} ${e.slot + 1}" }
            Car(e.slot, name.ifEmpty { "My Niro" }, "${e.year} ${e.model}".trim(), e.year.toIntOrNull(), e.paint, Model.of(e.model) ?: Model.NIRO, e.trim)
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
