package com.example.service

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.domain.NormalizedRegion
import com.example.domain.RegionWatcherKind
import com.example.domain.ScreenCoord
import com.example.util.PermissionHelper
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Interactive floating overlays for:
 * 1) Selecting a screen ROI rectangle (with watcher mode choice: OCR, Text Copier, or Both)
 * 2) Picking a single screen tap coordinate (used for TeamCode double-tap coordinate saving)
 */
object RegionSelectorOverlay {

    private var activeRegionRoot: View? = null
    private var activeCoordRoot: View? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun isShowing(): Boolean = activeRegionRoot != null || activeCoordRoot != null

    fun dismissAll(context: Context) {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return
        activeRegionRoot?.let {
            runCatching { wm.removeView(it) }
            activeRegionRoot = null
        }
        activeCoordRoot?.let {
            runCatching { wm.removeView(it) }
            activeCoordRoot = null
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun showRegionPicker(
        context: Context,
        title: String,
        initialRegion: NormalizedRegion?,
        allowKindSelection: Boolean,
        accentHex: String = "#38BDF8",
        onSave: (NormalizedRegion?) -> Unit,
        onCancel: () -> Unit = {}
    ) {
        if (!PermissionHelper.hasOverlayPermission(context)) {
            onCancel()
            return
        }
        dismissAll(context)

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val dm = context.resources.displayMetrics
        val sw = dm.widthPixels.coerceAtLeast(1)
        val sh = dm.heightPixels.coerceAtLeast(1)

        val initLeft = ((initialRegion?.left ?: 0.12f) * sw).coerceIn(16f, sw * 0.7f)
        val initTop = ((initialRegion?.top ?: 0.25f) * sh).coerceIn(48f, sh * 0.7f)
        val initRight = ((initialRegion?.right ?: 0.88f) * sw).coerceIn(initLeft + dp(context, 72), sw - 16f)
        val initBottom = ((initialRegion?.bottom ?: 0.62f) * sh).coerceIn(initTop + dp(context, 72), sh - 48f)

        var selectedKind = initialRegion?.watcherKind ?: RegionWatcherKind.BOTH

        val root = FrameLayout(context)
        val selectionRect = RectF(initLeft, initTop, initRight, initBottom)
        val canvasView = RegionBoxView(
            context = context,
            rect = selectionRect,
            accentColor = Color.parseColor(accentHex),
            minSizePx = dp(context, 64).toFloat(),
            maxWidth = sw.toFloat(),
            maxHeight = sh.toFloat()
        ).apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(canvasView)

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 12))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 18).toFloat()
                setColor(Color.parseColor("#E60F172A"))
                setStroke(dp(context, 1), Color.parseColor("#334155"))
            }
            elevation = dp(context, 14).toFloat()
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                setMargins(dp(context, 14), dp(context, 12), dp(context, 14), dp(context, 28))
            }
        }

        val headerText = TextView(context).apply {
            text = title
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        val subText = TextView(context).apply {
            text = "Drag inside box to move • Drag corners to resize"
            setTextColor(Color.parseColor("#94A3B8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, dp(context, 2), 0, dp(context, 8))
        }
        panel.addView(headerText)
        panel.addView(subText)

        if (allowKindSelection) {
            val chipRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(context, 10)
                }
            }

            val chipViews = LinkedHashMap<RegionWatcherKind, TextView>()
            fun refreshChips() {
                chipViews.forEach { (kind, tv) ->
                    val active = kind == selectedKind
                    tv.setTextColor(if (active) Color.parseColor("#082F49") else Color.parseColor("#CBD5E1"))
                    tv.background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(context, 10).toFloat()
                        setColor(if (active) Color.parseColor(accentHex) else Color.parseColor("#1E293B"))
                    }
                }
            }

            RegionWatcherKind.entries.forEachIndexed { idx, kind ->
                val chip = TextView(context).apply {
                    text = kind.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                    setTypeface(Typeface.DEFAULT_BOLD)
                    gravity = Gravity.CENTER
                    setPadding(dp(context, 6), dp(context, 8), dp(context, 6), dp(context, 8))
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        if (idx > 0) marginStart = dp(context, 6)
                    }
                    setOnClickListener {
                        selectedKind = kind
                        refreshChips()
                    }
                }
                chipViews[kind] = chip
                chipRow.addView(chip)
            }
            refreshChips()
            panel.addView(chipRow)
        }

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun makeActionBtn(label: String, bgHex: String, fgHex: String, weight: Float = 1f, marginStartDp: Int = 0, onClick: () -> Unit): TextView {
            return TextView(context).apply {
                text = label
                setTextColor(Color.parseColor(fgHex))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                setPadding(dp(context, 8), dp(context, 10), dp(context, 8), dp(context, 10))
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(context, 10).toFloat()
                    setColor(Color.parseColor(bgHex))
                }
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    weight
                ).apply {
                    if (marginStartDp > 0) marginStart = dp(context, marginStartDp)
                }
                setOnClickListener { onClick() }
            }
        }

        val cancelBtn = makeActionBtn("Cancel", "#334155", "#E2E8F0", weight = 0.85f) {
            dismissAll(context)
            onCancel()
        }
        val clearBtn = makeActionBtn("Full Screen", "#7F1D1D", "#FECACA", weight = 1f, marginStartDp = 8) {
            dismissAll(context)
            onSave(null)
        }
        val saveBtn = makeActionBtn("Save Area", accentHex, "#082F49", weight = 1.15f, marginStartDp = 8) {
            val viewW = canvasView.width.takeIf { it > 0 }?.toFloat() ?: sw.toFloat()
            val viewH = canvasView.height.takeIf { it > 0 }?.toFloat() ?: sh.toFloat()
            val region = NormalizedRegion(
                left = (selectionRect.left / viewW).coerceIn(0f, 1f),
                top = (selectionRect.top / viewH).coerceIn(0f, 1f),
                right = (selectionRect.right / viewW).coerceIn(0f, 1f),
                bottom = (selectionRect.bottom / viewH).coerceIn(0f, 1f),
                watcherKind = selectedKind
            )
            dismissAll(context)
            onSave(if (region.isValid()) region else null)
        }

        btnRow.addView(cancelBtn)
        btnRow.addView(clearBtn)
        btnRow.addView(saveBtn)
        panel.addView(btnRow)
        root.addView(panel)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        runCatching {
            wm.addView(root, params)
            activeRegionRoot = root
        }.onFailure {
            onCancel()
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    fun showCoordPicker(
        context: Context,
        slotNumber: Int,
        existingCoord1: ScreenCoord? = null,
        existingCoord2: ScreenCoord? = null,
        onPicked: (ScreenCoord) -> Unit,
        onCancel: () -> Unit = {}
    ) {
        if (!PermissionHelper.hasOverlayPermission(context)) {
            onCancel()
            return
        }
        dismissAll(context)

        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val root = FrameLayout(context)

        var pickedMarker: ScreenCoord? = null
        val backdrop = object : View(context) {
            private val dimPaint = Paint().apply { color = Color.parseColor("#55020617") }
            private val savedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#22C55E")
                style = Paint.Style.STROKE
                strokeWidth = dp(context, 3).toFloat()
            }
            private val newPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#A855F7")
                style = Paint.Style.FILL
            }
            private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = dp(context, 12).toFloat()
                typeface = Typeface.DEFAULT_BOLD
            }

            override fun onDraw(canvas: Canvas) {
                super.onDraw(canvas)
                canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), dimPaint)
                existingCoord1?.let { c ->
                    canvas.drawCircle(c.x, c.y, dp(context, 14).toFloat(), savedPaint)
                    canvas.drawText("1", c.x - dp(context, 4), c.y + dp(context, 4), labelPaint)
                }
                existingCoord2?.let { c ->
                    canvas.drawCircle(c.x, c.y, dp(context, 14).toFloat(), savedPaint)
                    canvas.drawText("2", c.x - dp(context, 4), c.y + dp(context, 4), labelPaint)
                }
                pickedMarker?.let { c ->
                    canvas.drawCircle(c.x, c.y, dp(context, 18).toFloat(), newPaint)
                }
            }
        }.apply {
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }
        root.addView(backdrop)

        val banner = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(context, 14), dp(context, 10), dp(context, 10), dp(context, 10))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 16).toFloat()
                setColor(Color.parseColor("#EE0F172A"))
                setStroke(dp(context, 2), Color.parseColor("#A855F7"))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP or Gravity.CENTER_HORIZONTAL
            ).apply {
                topMargin = dp(context, 48)
            }
        }

        val infoLabel = TextView(context).apply {
            text = "Tap screen to save Click #$slotNumber"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        val cancelBtn = TextView(context).apply {
            text = "Cancel"
            setTextColor(Color.parseColor("#FECACA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(dp(context, 10), dp(context, 6), dp(context, 10), dp(context, 6))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(context, 8).toFloat()
                setColor(Color.parseColor("#7F1D1D"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(context, 12)
            }
            setOnClickListener {
                dismissAll(context)
                onCancel()
            }
        }
        banner.addView(infoLabel)
        banner.addView(cancelBtn)
        root.addView(banner)

        backdrop.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                val coord = ScreenCoord(event.rawX, event.rawY)
                pickedMarker = coord
                backdrop.invalidate()
                mainHandler.postDelayed({
                    dismissAll(context)
                    onPicked(coord)
                }, 140L)
                true
            } else {
                false
            }
        }

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        runCatching {
            wm.addView(root, params)
            activeCoordRoot = root
        }.onFailure {
            onCancel()
        }
    }

    private class RegionBoxView(
        context: Context,
        private val rect: RectF,
        private val accentColor: Int,
        private val minSizePx: Float,
        private val maxWidth: Float,
        private val maxHeight: Float
    ) : View(context) {

        private enum class DragHandle {
            NONE, MOVE, TOP_LEFT, TOP_RIGHT, BOTTOM_LEFT, BOTTOM_RIGHT
        }

        private val handleRadius = dp(context, 13).toFloat()
        private val hitSlop = dp(context, 30).toFloat()
        private var currentHandle = DragHandle.NONE
        private var lastTouchX = 0f
        private var lastTouchY = 0f

        private val dimPaint = Paint().apply {
            color = Color.parseColor("#88020617")
        }
        private val clearPaint = Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.STROKE
            strokeWidth = dp(context, 3).toFloat()
        }
        private val handlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.FILL
        }

        init {
            setLayerType(LAYER_TYPE_SOFTWARE, null)
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat().coerceAtLeast(1f)
            val h = height.toFloat().coerceAtLeast(1f)
            canvas.drawRect(0f, 0f, w, h, dimPaint)
            canvas.drawRect(rect, clearPaint)
            canvas.drawRect(rect, borderPaint)
            canvas.drawCircle(rect.left, rect.top, handleRadius, handlePaint)
            canvas.drawCircle(rect.right, rect.top, handleRadius, handlePaint)
            canvas.drawCircle(rect.left, rect.bottom, handleRadius, handlePaint)
            canvas.drawCircle(rect.right, rect.bottom, handleRadius, handlePaint)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            val w = width.toFloat().takeIf { it > 0 } ?: maxWidth
            val h = height.toFloat().takeIf { it > 0 } ?: maxHeight
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    lastTouchX = event.x
                    lastTouchY = event.y
                    currentHandle = when {
                        hypot(event.x - rect.left, event.y - rect.top) <= hitSlop -> DragHandle.TOP_LEFT
                        hypot(event.x - rect.right, event.y - rect.top) <= hitSlop -> DragHandle.TOP_RIGHT
                        hypot(event.x - rect.left, event.y - rect.bottom) <= hitSlop -> DragHandle.BOTTOM_LEFT
                        hypot(event.x - rect.right, event.y - rect.bottom) <= hitSlop -> DragHandle.BOTTOM_RIGHT
                        rect.contains(event.x, event.y) -> DragHandle.MOVE
                        else -> DragHandle.NONE
                    }
                    return currentHandle != DragHandle.NONE
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = event.x - lastTouchX
                    val dy = event.y - lastTouchY
                    lastTouchX = event.x
                    lastTouchY = event.y

                    when (currentHandle) {
                        DragHandle.MOVE -> {
                            val bw = rect.width()
                            val bh = rect.height()
                            val newLeft = (rect.left + dx).coerceIn(0f, (w - bw).coerceAtLeast(0f))
                            val newTop = (rect.top + dy).coerceIn(0f, (h - bh).coerceAtLeast(0f))
                            rect.set(newLeft, newTop, newLeft + bw, newTop + bh)
                        }
                        DragHandle.TOP_LEFT -> {
                            rect.left = (rect.left + dx).coerceIn(0f, rect.right - minSizePx)
                            rect.top = (rect.top + dy).coerceIn(0f, rect.bottom - minSizePx)
                        }
                        DragHandle.TOP_RIGHT -> {
                            rect.right = (rect.right + dx).coerceIn(rect.left + minSizePx, w)
                            rect.top = (rect.top + dy).coerceIn(0f, rect.bottom - minSizePx)
                        }
                        DragHandle.BOTTOM_LEFT -> {
                            rect.left = (rect.left + dx).coerceIn(0f, rect.right - minSizePx)
                            rect.bottom = (rect.bottom + dy).coerceIn(rect.top + minSizePx, h)
                        }
                        DragHandle.BOTTOM_RIGHT -> {
                            rect.right = (rect.right + dx).coerceIn(rect.left + minSizePx, w)
                            rect.bottom = (rect.bottom + dy).coerceIn(rect.top + minSizePx, h)
                        }
                        DragHandle.NONE -> Unit
                    }
                    invalidate()
                    return abs(dx) >= 0f || currentHandle != DragHandle.NONE
                }

                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    currentHandle = DragHandle.NONE
                    return true
                }
            }
            return false
        }
    }

    private fun dp(context: Context, value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }
}
