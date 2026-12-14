package com.example.service

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.FrameLayout
import android.widget.TextView
import com.example.util.ClipboardHelper
import com.example.util.PermissionHelper
import kotlin.math.abs

/**
 * Independent floating bubble exclusively for TeamCode mode:
 * - Single tap: Toggle waiting for 7-digit code on screen -> click saved Coord #1 & #2
 * - Double tap: Pick Tap Coord #1 on first double-tap, Coord #2 on second double-tap
 * - Triple tap: Open screen ROI selector for TeamCode watching area
 * - Long press: Toggle Continuous TeamCode OCR Watcher (strips middle dots up to 8+ dots -> clicks coords)
 */
class TeamCodeBubbleManager(
    private val context: Context,
    private val onSingleTapToggleWaiting: () -> Unit,
    private val onDoubleTapPickCoord: () -> Unit,
    private val onTripleTapSelectArea: () -> Unit,
    private val onLongPressToggleOcrWatcher: () -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var activeFocusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null
    private var activeFallbackRunnable: Runnable? = null

    private var rootContainer: FrameLayout? = null
    private var collapsedOrb: FrameLayout? = null
    private var orbLabel: TextView? = null
    private var statusBadge: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var isShowing = false
    private var isWaitingActive = false
    private var isOcrActive = false
    private var hasWatchRegion = false
    private var nextCoordSlot = 1

    private var lastTapUpMillis = 0L
    private var pendingTapCount = 0
    private var longPressTriggered = false

    private val bubbleSizePx = dp(52)
    private val edgeMarginPx = dp(10)

    private val restoreLabelRunnable = Runnable {
        updateOrbAppearance()
    }

    private val dispatchTapRunnable = Runnable {
        val count = pendingTapCount
        pendingTapCount = 0
        lastTapUpMillis = 0L
        when (count) {
            1 -> onSingleTapToggleWaiting()
            2 -> onDoubleTapPickCoord()
        }
    }

    private val longPressRunnable = Runnable {
        longPressTriggered = true
        pendingTapCount = 0
        lastTapUpMillis = 0L
        mainHandler.removeCallbacks(dispatchTapRunnable)
        ClipboardHelper.vibrateShort(context, 45L)
        onLongPressToggleOcrWatcher()
    }

    fun showOrUpdate(
        waitingActive: Boolean,
        ocrActive: Boolean,
        regionSet: Boolean,
        nextCoordSlotToPick: Int
    ) {
        isWaitingActive = waitingActive
        isOcrActive = ocrActive
        hasWatchRegion = regionSet
        nextCoordSlot = nextCoordSlotToPick

        if (!PermissionHelper.hasOverlayPermission(context)) {
            hide()
            return
        }
        if (!isShowing) {
            createOverlayView()
        }
        updateOrbAppearance()
        reportBounds()
    }

    private fun reportBounds() {
        val params = layoutParams
        if (!isShowing || params == null) {
            OverlayBoundsRegistry.updateRect("teamcode_bubble", null)
        } else {
            val pad = dp(8)
            OverlayBoundsRegistry.updateRect(
                "teamcode_bubble",
                Rect(
                    params.x - pad,
                    params.y - pad,
                    params.x + bubbleSizePx + pad,
                    params.y + bubbleSizePx + dp(18)
                )
            )
        }
    }

    fun showTriggeredCheckBriefly() {
        if (!isShowing) return
        mainHandler.removeCallbacks(restoreLabelRunnable)
        orbLabel?.text = "✅"
        mainHandler.postDelayed(restoreLabelRunnable, 1100L)
    }

    /**
     * Copies [code] smoothly to clipboard (using zero-wait direct copy when allowed, or brief
     * overlay focus on Android 10+ when a game/other app holds window focus), then invokes [onCopied].
     */
    fun copyInstantAndThen(code: String, onCopied: () -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { copyInstantAndThen(code, onCopied) }
            return
        }

        if (ClipboardHelper.copyAndVerifyDirect(context, code)) {
            onCopied()
            return
        }

        val isInteractive = powerManager?.isInteractive ?: true
        val view = rootContainer
        val params = layoutParams
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            !isShowing ||
            !isInteractive ||
            view == null ||
            params == null
        ) {
            ClipboardHelper.copyToClipboard(context, code)
            onCopied()
            return
        }

        cancelPendingFocusCopy()

        try {
            if ((params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0) {
                params.flags = (params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) and
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL.inv()
                windowManager.updateViewLayout(view, params)
            }

            var completed = false

            fun finishCopy() {
                if (completed) return
                completed = true
                cancelPendingFocusCopy()
                ClipboardHelper.copyToClipboard(context, code)
                restoreNonFocusableFlags()
                onCopied()
            }

            val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) {
                    finishCopy()
                }
            }
            val fallbackRunnable = Runnable { finishCopy() }

            activeFocusListener = focusListener
            activeFallbackRunnable = fallbackRunnable

            if (view.viewTreeObserver.isAlive) {
                view.viewTreeObserver.addOnWindowFocusChangeListener(focusListener)
            }

            params.flags = (params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()) or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
            view.isFocusable = true
            view.isFocusableInTouchMode = true
            windowManager.updateViewLayout(view, params)
            view.requestFocus()

            mainHandler.postDelayed(fallbackRunnable, 40L)
        } catch (_: Exception) {
            cancelPendingFocusCopy()
            restoreNonFocusableFlags()
            ClipboardHelper.copyToClipboard(context, code)
            onCopied()
        }
    }

    private fun cancelPendingFocusCopy() {
        activeFallbackRunnable?.let { mainHandler.removeCallbacks(it) }
        activeFallbackRunnable = null
        val view = rootContainer
        val listener = activeFocusListener
        activeFocusListener = null
        if (view != null && listener != null && view.viewTreeObserver.isAlive) {
            try {
                view.viewTreeObserver.removeOnWindowFocusChangeListener(listener)
            } catch (_: Exception) {
            }
        }
    }

    private fun restoreNonFocusableFlags() {
        val view = rootContainer ?: return
        val params = layoutParams ?: return
        if (!isShowing) return
        try {
            if ((params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0) {
                params.flags = (params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) and
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL.inv()
                windowManager.updateViewLayout(view, params)
            }
        } catch (_: Exception) {
        }
    }

    fun hide() {
        cancelPendingFocusCopy()
        mainHandler.removeCallbacksAndMessages(null)
        pendingTapCount = 0
        longPressTriggered = false
        if (isShowing && rootContainer != null) {
            try {
                windowManager.removeView(rootContainer)
            } catch (_: Exception) {
            }
        }
        rootContainer = null
        collapsedOrb = null
        orbLabel = null
        statusBadge = null
        layoutParams = null
        isShowing = false
        OverlayBoundsRegistry.updateRect("teamcode_bubble", null)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayView() {
        val screenWidth = context.resources.displayMetrics.widthPixels
        val initialX = edgeMarginPx
        val initialY = dp(260)

        val windowType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            windowType,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = initialX
            y = initialY
        }

        val root = FrameLayout(context).apply {
            clipChildren = false
            clipToPadding = false
        }

        val orb = FrameLayout(context).apply {
            layoutParams = FrameLayout.LayoutParams(bubbleSizePx, bubbleSizePx)
            elevation = dp(8).toFloat()
        }

        val label = TextView(context).apply {
            text = "TC"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        }

        val badge = TextView(context).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 8.5f)
            setTypeface(Typeface.DEFAULT_BOLD)
            gravity = Gravity.CENTER
            setPadding(dp(4), dp(1), dp(4), dp(1))
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(6).toFloat()
                setColor(Color.parseColor("#0F172A"))
                setStroke(dp(1), Color.parseColor("#C084FC"))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
        }

        orb.addView(label)
        root.addView(orb)
        root.addView(badge)

        var startX = 0
        var startY = 0
        var initialTouchX = 0f
        var initialTouchY = 0f
        var isDragging = false
        val touchSlop = dp(8)

        root.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = params.x
                    startY = params.y
                    initialTouchX = event.rawX
                    initialTouchY = event.rawY
                    isDragging = false
                    longPressTriggered = false
                    mainHandler.removeCallbacks(longPressRunnable)
                    mainHandler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - initialTouchX).toInt()
                    val dy = (event.rawY - initialTouchY).toInt()
                    if (!isDragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        isDragging = true
                        mainHandler.removeCallbacks(longPressRunnable)
                        mainHandler.removeCallbacks(dispatchTapRunnable)
                        pendingTapCount = 0
                        lastTapUpMillis = 0L
                    }
                    if (isDragging) {
                        val maxX = (screenWidth - bubbleSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
                        val maxY = (context.resources.displayMetrics.heightPixels - bubbleSizePx - dp(32))
                            .coerceAtLeast(dp(48))
                        params.x = (startX + dx).coerceIn(edgeMarginPx, maxX)
                        params.y = (startY + dy).coerceIn(dp(36), maxY)
                        try {
                            windowManager.updateViewLayout(root, params)
                            reportBounds()
                        } catch (_: Exception) {
                        }
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    if (longPressTriggered) {
                        longPressTriggered = false
                        return@setOnTouchListener true
                    }
                    if (!isDragging) {
                        val now = System.currentTimeMillis()
                        mainHandler.removeCallbacks(dispatchTapRunnable)
                        pendingTapCount = if (now - lastTapUpMillis <= MULTI_TAP_WINDOW_MS) {
                            pendingTapCount + 1
                        } else {
                            1
                        }
                        lastTapUpMillis = now
                        if (pendingTapCount >= 3) {
                            pendingTapCount = 0
                            lastTapUpMillis = 0L
                            ClipboardHelper.vibrateShort(context, 35L)
                            onTripleTapSelectArea()
                        } else {
                            mainHandler.postDelayed(dispatchTapRunnable, MULTI_TAP_WINDOW_MS)
                        }
                    } else {
                        pendingTapCount = 0
                        lastTapUpMillis = 0L
                        snapToNearestEdge(root, params)
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    mainHandler.removeCallbacks(longPressRunnable)
                    mainHandler.removeCallbacks(dispatchTapRunnable)
                    pendingTapCount = 0
                    lastTapUpMillis = 0L
                    longPressTriggered = false
                    true
                }

                else -> false
            }
        }

        try {
            windowManager.addView(root, params)
            rootContainer = root
            collapsedOrb = orb
            orbLabel = label
            statusBadge = badge
            layoutParams = params
            isShowing = true
        } catch (_: Exception) {
            isShowing = false
        }
    }

    private fun snapToNearestEdge(root: View, params: WindowManager.LayoutParams) {
        val screenWidth = context.resources.displayMetrics.widthPixels
        val center = params.x + bubbleSizePx / 2
        val targetX = if (center >= screenWidth / 2) {
            (screenWidth - bubbleSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        } else {
            edgeMarginPx
        }
        ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 160L
            interpolator = DecelerateInterpolator()
            addUpdateListener { anim ->
                if (!isShowing) return@addUpdateListener
                params.x = anim.animatedValue as Int
                try {
                    windowManager.updateViewLayout(root, params)
                    reportBounds()
                } catch (_: Exception) {
                }
            }
            start()
        }
    }

    private fun updateOrbAppearance() {
        val orb = collapsedOrb ?: return
        val label = orbLabel ?: return
        val badge = statusBadge

        val fillHex = when {
            isOcrActive -> "#9333EA"
            isWaitingActive -> "#059669"
            else -> "#334155"
        }
        val strokeHex = when {
            isOcrActive -> "#FACC15"
            isWaitingActive -> "#6EE7B7"
            else -> "#94A3B8"
        }
        orb.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.parseColor(fillHex))
            setStroke(dp(3), Color.parseColor(strokeHex))
        }
        label.text = if (isOcrActive) "OCR" else "TC"

        if (badge != null) {
            val statusStr = buildString {
                append("C$nextCoordSlot")
                if (hasWatchRegion) append("•ROI")
            }
            badge.text = statusStr
            badge.visibility = View.VISIBLE
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }

    companion object {
        private const val MULTI_TAP_WINDOW_MS = 235L
        private const val LONG_PRESS_MS = 480L
    }
}
