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
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.example.R
import com.example.domain.AppCaseMode
import com.example.util.ClipboardHelper
import com.example.util.PermissionHelper
import kotlin.math.abs

class FloatingBubbleManager(
    private val context: Context,
    private val onToggleMonitoring: () -> Unit,
    private val onDoubleTapOcr: () -> Unit = {},
    private val onTripleTapToggleContinuousOcr: () -> Unit = {},
    private val onLongPressSelectArea: () -> Unit = {},
    private val onBeforeRequestFocus: () -> Unit = {},
    private val onClipboardSynced: (String) -> Unit
) {
    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootContainer: FrameLayout? = null
    private var collapsedOrb: FrameLayout? = null
    private var orbIcon: ImageView? = null
    private var orbCheckText: TextView? = null
    private var statusBadge: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null

    private var isShowing = false
    private var isActive = true
    private var activeCaseMode = AppCaseMode.MYCODE_G7F
    private var isContinuousOcrActive = false
    private var hasWatchRegion = false
    private var isSnappedRight = true

    private var lastTapUpMillis = 0L
    private var pendingTapCount = 0
    private var longPressTriggered = false

    private var activeFocusListener: ViewTreeObserver.OnWindowFocusChangeListener? = null
    private var activeFallbackRunnable: Runnable? = null

    private val bubbleSizePx = dp(54)
    private val edgeMarginPx = dp(10)

    private val clearCheckRunnable = Runnable {
        orbCheckText?.visibility = View.GONE
        orbIcon?.visibility = View.VISIBLE
    }

    private val dispatchTapRunnable = Runnable {
        val count = pendingTapCount
        pendingTapCount = 0
        lastTapUpMillis = 0L
        when (count) {
            1 -> onToggleMonitoring()
            2 -> onDoubleTapOcr()
        }
    }

    private val longPressRunnable = Runnable {
        longPressTriggered = true
        pendingTapCount = 0
        lastTapUpMillis = 0L
        mainHandler.removeCallbacks(dispatchTapRunnable)
        ClipboardHelper.vibrateShort(context, 45L)
        onLongPressSelectArea()
    }

    @SuppressLint("ClickableViewAccessibility")
    fun showOrUpdate(
        active: Boolean,
        caseMode: AppCaseMode = activeCaseMode,
        continuousOcrActive: Boolean = isContinuousOcrActive,
        regionSet: Boolean = hasWatchRegion
    ) {
        isActive = active
        activeCaseMode = caseMode
        isContinuousOcrActive = continuousOcrActive
        hasWatchRegion = regionSet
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
            OverlayBoundsRegistry.updateRect("main_bubble", null)
        } else {
            val pad = dp(8)
            OverlayBoundsRegistry.updateRect(
                "main_bubble",
                Rect(
                    params.x - pad,
                    params.y - pad,
                    params.x + bubbleSizePx + pad,
                    params.y + bubbleSizePx + dp(18)
                )
            )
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
        orbIcon = null
        orbCheckText = null
        statusBadge = null
        layoutParams = null
        isShowing = false
        OverlayBoundsRegistry.updateRect("main_bubble", null)
    }

    fun copyInstant(clipboardText: String, showCheckImmediately: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { copyInstant(clipboardText, showCheckImmediately) }
            return
        }
        if (ClipboardHelper.copyAndVerifyDirect(context, clipboardText)) {
            onClipboardSynced(clipboardText)
            if (showCheckImmediately) {
                showCheckmarkBriefly()
            }
            return
        }
        if (!isShowing) {
            if (ClipboardHelper.copyToClipboard(context, clipboardText)) {
                onClipboardSynced(clipboardText)
            }
            return
        }
        copyViaOverlayFocus(clipboardText, directAlreadyAttempted = true)
        if (showCheckImmediately) {
            showCheckmarkBriefly()
        }
    }

    fun showCheckmarkBriefly() {
        if (!isShowing) return
        mainHandler.removeCallbacks(clearCheckRunnable)
        orbIcon?.visibility = View.GONE
        orbCheckText?.visibility = View.VISIBLE
        mainHandler.postDelayed(clearCheckRunnable, 1200L)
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

    fun copyViaOverlayFocus(code: String, directAlreadyAttempted: Boolean = false) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            mainHandler.post { copyViaOverlayFocus(code, directAlreadyAttempted) }
            return
        }
        if (!directAlreadyAttempted && ClipboardHelper.copyAndVerifyDirect(context, code)) {
            onClipboardSynced(code)
            return
        }

        val isInteractive = powerManager?.isInteractive ?: true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            if (ClipboardHelper.copyToClipboard(context, code)) {
                onClipboardSynced(code)
            }
            return
        }

        val view = rootContainer ?: return
        val params = layoutParams ?: return
        if (!isShowing || !isInteractive) {
            return
        }

        cancelPendingFocusCopy()
        onBeforeRequestFocus()

        try {
            if ((params.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) == 0) {
                params.flags = (params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE) and
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL.inv()
                windowManager.updateViewLayout(view, params)
            }

            var completed = false

            fun finishCopy(fromFocusGain: Boolean) {
                if (completed) return
                completed = true
                cancelPendingFocusCopy()
                val copied = ClipboardHelper.copyToClipboard(context, code)
                val verified = if (copied && (fromFocusGain || view.hasWindowFocus())) {
                    true
                } else {
                    copied && ClipboardHelper.getCurrentClipboardText(context) == code
                }
                restoreNonFocusableFlags()
                if (verified) {
                    onClipboardSynced(code)
                }
            }

            val focusListener = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
                if (hasFocus) {
                    finishCopy(fromFocusGain = true)
                }
            }
            val fallbackRunnable = Runnable { finishCopy(fromFocusGain = false) }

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

    @SuppressLint("ClickableViewAccessibility")
    private fun createOverlayView() {
        val screenWidth = context.resources.displayMetrics.widthPixels
        val initialX = (screenWidth - bubbleSizePx - edgeMarginPx).coerceAtLeast(edgeMarginPx)
        val initialY = dp(180)
        isSnappedRight = true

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
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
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

        val icon = ImageView(context).apply {
            val iconSize = dp(24)
            layoutParams = FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER)
        }

        val checkText = TextView(context).apply {
            text = "✅"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            gravity = Gravity.CENTER
            visibility = View.GONE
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
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(6).toFloat()
                setColor(Color.parseColor("#0F172A"))
                setStroke(dp(1), Color.parseColor("#38BDF8"))
            }
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            )
        }

        orb.addView(icon)
        orb.addView(checkText)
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
                        val maxX = (context.resources.displayMetrics.widthPixels - bubbleSizePx - edgeMarginPx)
                            .coerceAtLeast(edgeMarginPx)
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
                            onTripleTapToggleContinuousOcr()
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
            orbIcon = icon
            orbCheckText = checkText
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
        val snapRight = center >= screenWidth / 2
        isSnappedRight = snapRight

        val targetX = if (snapRight) {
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
        val icon = orbIcon ?: return
        val badge = statusBadge

        if (isActive || isContinuousOcrActive) {
            when (activeCaseMode) {
                AppCaseMode.MYCODE_G7F -> {
                    orb.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#10B981"))
                        setStroke(dp(3), Color.parseColor(if (isContinuousOcrActive) "#FACC15" else "#A7F3D0"))
                    }
                }
                AppCaseMode.GARENA_CODE -> {
                    orb.background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.parseColor("#0284C7"))
                        setStroke(dp(3), Color.parseColor(if (isContinuousOcrActive) "#FACC15" else "#7DD3FC"))
                    }
                }
                AppCaseMode.BOTH -> {
                    orb.background = GradientDrawable(
                        GradientDrawable.Orientation.TL_BR,
                        intArrayOf(Color.parseColor("#10B981"), Color.parseColor("#7C3AED"))
                    ).apply {
                        shape = GradientDrawable.OVAL
                        setStroke(dp(3), Color.parseColor(if (isContinuousOcrActive) "#FACC15" else "#C4B5FD"))
                    }
                }
            }
            icon.setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_bubble_bolt))
        } else {
            orb.background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#475569"))
                setStroke(dp(2), Color.parseColor(if (isContinuousOcrActive) "#FACC15" else "#94A3B8"))
            }
            icon.setImageDrawable(ContextCompat.getDrawable(context, R.drawable.ic_bubble_pause))
        }

        if (badge != null) {
            val badgeText = buildString {
                if (isContinuousOcrActive) append("OCR")
                if (hasWatchRegion) {
                    if (isNotEmpty()) append("•")
                    append("ROI")
                }
            }
            if (badgeText.isEmpty()) {
                badge.visibility = View.GONE
            } else {
                badge.text = badgeText
                badge.visibility = View.VISIBLE
            }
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
