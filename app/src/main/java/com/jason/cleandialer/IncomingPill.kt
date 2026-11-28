package com.jason.cleandialer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.Typeface
import android.net.Uri
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView

/** Round avatar bitmap for the pill: the contact photo if there is one, otherwise a letter on a purple circle. */
fun circleAvatarBitmap(context: Context, name: String, photoUri: String?, sizePx: Int): Bitmap {
    val out = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    val photo: Bitmap? = if (photoUri.isNullOrBlank()) null else try {
        context.contentResolver.openInputStream(Uri.parse(photoUri))?.use { BitmapFactory.decodeStream(it) }
    } catch (e: Exception) {
        null
    }

    if (photo != null) {
        // Center-crop the photo into a circle.
        val side = minOf(photo.width, photo.height)
        val src = Rect((photo.width - side) / 2, (photo.height - side) / 2, (photo.width + side) / 2, (photo.height + side) / 2)
        val dst = Rect(0, 0, sizePx, sizePx)
        canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, paint)
        paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
        canvas.drawBitmap(photo, src, dst, paint)
    } else {
        paint.color = Color.parseColor("#7C7EB4")
        canvas.drawCircle(sizePx / 2f, sizePx / 2f, sizePx / 2f, paint)
        paint.color = Color.WHITE
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        paint.textSize = sizePx * 0.45f
        val letter = name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "#"
        val y = sizePx / 2f - (paint.descent() + paint.ascent()) / 2f
        canvas.drawText(letter, sizePx / 2f, y, paint)
    }
    return out
}

/**
 * The iPhone-style call pill: a floating rounded bar at the top of the screen with the caller's photo,
 * name, and red/green buttons. It is drawn over other apps, so it needs "Display over other apps".
 */
class IncomingPill(private val context: Context) {

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: View? = null

    val isShowing get() = view != null

    fun show(
        name: String,
        label: String,
        photoUri: String?,
        onAnswer: () -> Unit,
        onDecline: () -> Unit,
        onOpen: () -> Unit,
    ) {
        if (view != null || !canShow(context)) return

        val root = LayoutInflater.from(context).inflate(R.layout.incoming_pill, null)
        val density = context.resources.displayMetrics.density

        // Keep the pill below the status bar / camera cutout area.
        val statusId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
        val statusHeight = if (statusId > 0) context.resources.getDimensionPixelSize(statusId) else (24 * density).toInt()
        root.setPadding(root.paddingLeft, statusHeight / 2, root.paddingRight, root.paddingBottom)

        root.findViewById<ImageView>(R.id.pill_avatar)
            .setImageBitmap(circleAvatarBitmap(context, name, photoUri, (54 * density).toInt()))
        root.findViewById<TextView>(R.id.pill_name).text = name
        root.findViewById<TextView>(R.id.pill_label).text = label
        root.findViewById<View>(R.id.pill_accept).setOnClickListener { hide(); onAnswer() }
        root.findViewById<View>(R.id.pill_decline).setOnClickListener { hide(); onDecline() }
        root.findViewById<View>(R.id.pill_body).setOnClickListener { hide(); onOpen() }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP }

        try {
            windowManager.addView(root, params)
            view = root
        } catch (e: Exception) {
            view = null
        }
    }

    fun hide() {
        val v = view ?: return
        view = null
        try {
            windowManager.removeView(v)
        } catch (e: Exception) {
            // already removed
        }
    }

    companion object {
        fun canShow(context: Context) = Settings.canDrawOverlays(context)
    }
}
