package io.github.bobdallama.nirodirect

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge

/** Asks which car a widget is for. With one car there is nothing to ask. */
class WidgetSetup : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        if (AppWidgetManager.getInstance(this).getAppWidgetInfo(id)?.provider?.packageName != packageName) { finish(); return }
        val cars = if (AccountConnection.legacy(this)) Garage(SecureStore(this)).cars() else emptyList()
        fun done(slot: Int) {
            Widgets.choose(this, id, slot)
            setResult(Activity.RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
            finish()
        }
        if (cars.size < 2) { done(cars.firstOrNull()?.slot ?: 0); return }
        enableEdgeToEdge()
        setContent { ChooseCar(cars, ::done) }
    }
}
