package com.blockcolc.world.filament

import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.hypot

/** Tracks single-finger orbit drags, two-finger pinch zoom/tilt, and tap selection on the UI thread. */
internal class WorldTouchGestureController(context: Context) {
    private var lastX = 0f
    private var lastY = 0f
    private var downX = 0f
    private var downY = 0f
    private var downTimeMs = 0L
    private var touchMoved = false
    private var multiTouch = false
    private var cameraMovedNotified = false
    private var pinchDistance = 0.0
    private var pinchCenter = 0.0
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

    private fun pinchReference(event: MotionEvent) {
        pinchDistance = hypot((event.getX(1) - event.getX(0)).toDouble(), (event.getY(1) - event.getY(0)).toDouble())
        pinchCenter = (event.getY(0) + event.getY(1)) / 2.0
    }

    fun onFixtureTouch(
        event: MotionEvent,
        onDrag: (Float, Float) -> Unit,
        onPerformClick: () -> Unit,
    ): Boolean = when (event.actionMasked) {
        MotionEvent.ACTION_DOWN -> {
            lastX = event.x
            lastY = event.y
            true
        }
        MotionEvent.ACTION_MOVE -> {
            val dx = event.x - lastX
            val dy = event.y - lastY
            lastX = event.x
            lastY = event.y
            onDrag(dx, dy)
            true
        }
        MotionEvent.ACTION_UP -> {
            onPerformClick()
            true
        }
        else -> false
    }

    fun onGeneratedTouch(
        event: MotionEvent,
        density: Double,
        visibleBottom: Int?,
        requestDisallowIntercept: (Boolean) -> Unit,
        onResetGestureFlag: () -> Unit,
        onCameraMoved: () -> Unit,
        onPinch: (Double, Double, Double) -> Unit,
        onDrag: (Double, Double) -> Unit,
        onTap: (Double, Double) -> Unit,
        onPerformClick: () -> Unit,
    ): Boolean {
        if (BuildConfig.NATIVE_DIAGNOSTICS && event.actionMasked != MotionEvent.ACTION_MOVE) {
            android.util.Log.i("BlockcolcTouch", "action=${event.actionMasked} pointers=${event.pointerCount} x=${event.x} y=${event.y} bottom=$visibleBottom")
        }
        if (event.actionMasked == MotionEvent.ACTION_DOWN && (visibleBottom?.let { event.y >= it } == true || event.y < 0f)) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y; downTimeMs = event.eventTime
                lastX = event.x; lastY = event.y
                touchMoved = false; multiTouch = false; cameraMovedNotified = false; pinchDistance = 0.0
                requestDisallowIntercept(true)
                onResetGestureFlag()
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                multiTouch = true
                if (event.pointerCount == 2) pinchReference(event)
            }
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount == 2) {
                    val before = pinchDistance
                    val beforeCenter = pinchCenter
                    pinchReference(event)
                    val current = pinchDistance
                    val delta = (pinchCenter - beforeCenter) / density
                    if (before > 0 && current > 0) {
                        if (!cameraMovedNotified) {
                            cameraMovedNotified = true
                            onCameraMoved()
                        }
                        onPinch(before, current, delta)
                    }
                } else if (event.pointerCount == 1 && !multiTouch) {
                    val dx = (event.x - lastX) / density
                    val dy = (event.y - lastY) / density
                    lastX = event.x; lastY = event.y
                    if (hypot(event.x - downX, event.y - downY) > touchSlop) touchMoved = true
                    if (touchMoved) {
                        if (!cameraMovedNotified) {
                            cameraMovedNotified = true
                            onCameraMoved()
                        }
                        onDrag(dx, dy)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                requestDisallowIntercept(false)
                onResetGestureFlag()
                if (!touchMoved && !multiTouch && hypot(event.x - downX, event.y - downY) <= touchSlop) {
                    onPerformClick()
                    onTap(event.x.toDouble(), event.y.toDouble())
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                requestDisallowIntercept(false)
                multiTouch = false; touchMoved = false; cameraMovedNotified = false; pinchDistance = 0.0
                onResetGestureFlag()
            }
        }
        return true
    }
}
