package app.aurora.gallery.extra

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.view.View
import android.widget.RemoteViews
import app.aurora.gallery.R
import java.io.File

/** A home screen widget showing one photo the user picked. It is visible without the PIN. */
class PhotoWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) = draw(context, manager, ids)

    companion object {
        private fun file(context: Context) = File(context.filesDir, "widget.jpg")

        fun hasPicture(context: Context) = file(context).exists()

        /** Keeps a small copy, so the widget needs no access to the library. */
        fun choose(context: Context, uri: Uri) {
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val scale = minOf(1f, 600f / maxOf(info.size.width, info.size.height))
                decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
            }
            file(context).outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            refresh(context)
        }

        fun clear(context: Context) {
            file(context).delete()
            refresh(context)
        }

        fun isPlaced(context: Context) =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, PhotoWidget::class.java)).isNotEmpty()

        /** Asks the launcher to place the widget. False if it cannot. */
        fun place(context: Context): Boolean {
            val manager = AppWidgetManager.getInstance(context)
            return manager.isRequestPinAppWidgetSupported &&
                manager.requestPinAppWidget(ComponentName(context, PhotoWidget::class.java), null, null)
        }

        private fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            draw(context, manager, manager.getAppWidgetIds(ComponentName(context, PhotoWidget::class.java)))
        }

        private fun draw(context: Context, manager: AppWidgetManager, ids: IntArray) {
            if (ids.isEmpty()) return
            val views = RemoteViews(context.packageName, R.layout.photo_widget)
            val bitmap = file(context).takeIf { it.exists() }?.let { BitmapFactory.decodeFile(it.path) }
            if (bitmap != null) views.setImageViewBitmap(R.id.widget_image, bitmap)
            else views.setImageViewResource(R.id.widget_image, R.drawable.ic_fg)
            views.setViewVisibility(R.id.widget_hint, if (bitmap == null) View.VISIBLE else View.GONE)
            context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
                views.setOnClickPendingIntent(R.id.widget_root, PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE))
            }
            manager.updateAppWidget(ids, views)
        }
    }
}
