package io.github.bobdallama.nirodirect

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import java.io.File
import kotlin.math.max

/** The color of the car picture, as a 2019 to 2022 car and as a newer one, with Kia's names for each. [dark] ones get some light behind them on a dark screen. */
enum class CarColor(private val name19: String?, private val name23: String, val picture: Int?, val newer: Int, val dark: Boolean = false) {
    WHITE("Snow White Pearl", "Snow White Pearl", R.drawable.car19_white, R.drawable.car23_white), BLACK("Aurora Black Pearl", "Aurora Black Pearl", R.drawable.car19_black, R.drawable.car23_black, dark = true),
    GRAPHITE("Graphite Gray", "Interstellar Gray", R.drawable.car19_graphite, R.drawable.car23_graphite, dark = true), STEEL("Steel Gray", "Steel Gray", R.drawable.car19_steel, R.drawable.car23_steel),
    BLUE("Gravity Blue", "Mineral Blue", R.drawable.car19_blue, R.drawable.car23_blue), RED("Runway Red", "Runway Red", R.drawable.car19_red, R.drawable.car23_red),
    /** Only sold on newer cars. */
    GREEN(null, "Cityscape Green", null, R.drawable.car23_green);

    /** Null if that car never came in this color. */
    fun label(newer: Boolean): String? = if (newer) name23 else name19
    fun picture(newer: Boolean): Int = if (newer) this.newer else picture ?: R.drawable.car19_white

    companion object {
        /** The nearest of these to Kia's name for the paint, or null. */
        fun like(paint: String): CarColor? = paint.lowercase().let { p ->
            when {
                "black" in p -> BLACK; "white" in p -> WHITE; "red" in p -> RED; "blue" in p -> BLUE; "green" in p -> GREEN
                "steel" in p || "silver" in p -> STEEL; "graphite" in p || "gray" in p || "grey" in p -> GRAPHITE
                else -> null
            }
        }
    }
}

enum class CarYears(val label: String) { AUTO("Automatic"), OLD("2019 to 2022"), NEW("2023 and later") }

/** How one car is drawn. This is only about the picture: the model year used for commands is Kia's own and stays in [Garage]. */
data class CarLook(val color: CarColor = CarColor.WHITE, val years: CarYears = CarYears.AUTO, val newer: Boolean = false, /** Null while the color comes from Kia. */ val chosen: CarColor? = null, /** When the person's own photo was saved, or 0. */ val photo: Long = 0, val model: Model = Model.NIRO) {
    val picture get() = model.picture ?: color.picture(newer)
    val label get() = color.label(newer).orEmpty()

    companion object {
        private const val COLOR = "carColor"; private const val YEARS = "carYears"; private const val YEAR = "seenYear"; private const val PAINT = "seenPaint"; private const val PHOTO = "carPhoto"

        fun of(p: SharedPreferences, slot: Int): CarLook {
            val at = forSlot(slot)
            val model = CarKind.of(p, slot).model
            if (model != Model.NIRO) return CarLook(newer = true, photo = p.getLong(PHOTO + at, 0), model = model) // white only
            val chosen = CarColor.entries.firstOrNull { it.name == p.getString(COLOR + at, null) }
            val years = CarYears.entries.firstOrNull { it.name == p.getString(YEARS + at, null) } ?: CarYears.AUTO
            val newer = when (years) { CarYears.AUTO -> p.getInt(YEAR + at, 0) >= 2023; CarYears.OLD -> false; CarYears.NEW -> true }
            // A chosen green stays chosen, so it is back when the picture is a newer car again.
            val color = (chosen ?: CarColor.like(p.getString(PAINT + at, "")!!))?.takeIf { it.label(newer) != null } ?: CarColor.WHITE
            return CarLook(color, years, newer, chosen, p.getLong(PHOTO + at, 0))
        }
        /** Null goes back to the color from Kia. */
        fun color(p: SharedPreferences, slot: Int, c: CarColor?) = p.edit().putString(COLOR + forSlot(slot), c?.name).apply()
        fun years(p: SharedPreferences, slot: Int, y: CarYears) = p.edit().putString(YEARS + forSlot(slot), y.name).apply()
        fun photo(p: SharedPreferences, slot: Int, at: Long) = p.edit().putLong(PHOTO + forSlot(slot), at).apply()
        /** Remembers what Kia says about the cars, for [CarYears.AUTO] and the color. */
        fun learn(p: SharedPreferences, cars: List<Car>) = p.edit().apply { cars.forEach { putInt(YEAR + forSlot(it.slot), it.year ?: 0); putString(PAINT + forSlot(it.slot), it.paint); CarKind.learn(this, it) } }.apply()
    }
}

/** The person's own photo of a car, made smaller and kept inside the app. It is never sent anywhere. */
object CarPhoto {
    private fun file(context: Context, slot: Int) = File(context.filesDir, "photo$slot.jpg")

    /** Blocks. The decoder turns the photo upright, and the copy has none of its other details, such as where it was taken. */
    fun save(context: Context, slot: Int, from: Uri) {
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, from)) { d, info, _ ->
            val big = max(info.size.width, info.size.height)
            if (big > 1000) d.setTargetSize(max(1, info.size.width * 1000 / big), max(1, info.size.height * 1000 / big))
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        file(context, slot).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 88, it) }
    }

    fun read(context: Context, slot: Int, small: Boolean = false): Bitmap? =
        BitmapFactory.decodeFile(file(context, slot).path, BitmapFactory.Options().apply { if (small) inSampleSize = 2 })

    fun delete(context: Context, slot: Int) { file(context, slot).delete() }
}
