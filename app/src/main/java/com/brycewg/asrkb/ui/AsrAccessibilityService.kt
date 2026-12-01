// Modified for the independent BiBi Keyboard Privacy edition.
package com.brycewg.asrkb.ui

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.text.InputType
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import com.brycewg.asrkb.LocaleHelper
import com.brycewg.asrkb.store.Prefs
import com.brycewg.asrkb.store.debug.DebugLogManager
import com.brycewg.asrkb.ui.floating.FloatingAsrService
import com.brycewg.asrkb.ui.floating.FloatingImeHints
import com.brycewg.asrkb.util.isSensitiveForDictation

/**
 * 无障碍服务,用于悬浮球语音识别后将文本插入到当前焦点的输入框中
 */
class AsrAccessibilityService :
    AccessibilityService(),
    SensorEventListener {

    override fun attachBaseContext(newBase: Context?) {
        val wrapped = newBase?.let { LocaleHelper.wrap(it) }
        super.attachBaseContext(wrapped ?: newBase)
    }

    companion object {
        private const val TAG = "AsrAccessibilityService"
        private var instance: AsrAccessibilityService? = null

        fun refreshShakeSensor() {
            instance?.updateShakeSensorRegistration()
        }

        fun isEnabled(): Boolean = instance != null

        internal fun captureTextTarget(): ((String) -> Boolean)? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instance?.createTextTarget()
        } else {
            null
        }
    }

    private var inputGeneration = 0L

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    override fun onCreateInputMethod(): InputMethod = object : InputMethod(this) {
        override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
            super.onStartInput(attribute, restarting)
            inputGeneration++
            tryDispatchImeVisibilityHint()
        }

        override fun onFinishInput() {
            super.onFinishInput()
            inputGeneration++
            maybeDispatchImeWindowHiddenStop(false)
            updateImeVisibilityState(false)
        }
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun createTextTarget(): ((String) -> Boolean)? {
        val method = inputMethod ?: return null
        val editor = method.currentInputEditorInfo ?: return null
        if (editor.inputType == InputType.TYPE_NULL || editor.isSensitiveForDictation()) return null
        val connection = method.currentInputConnection ?: return null
        val generation = inputGeneration
        return { text ->
            if (instance !== this || generation != inputGeneration) {
                false
            } else {
                try {
                    connection.commitText(text, 1, null)
                    true
                } catch (_: RuntimeException) {
                    false
                }
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.d(TAG, "Accessibility service connected")
        DebugLogManager.log("a11y", "service_connected")
        updateShakeSensorRegistration()
        // 刚连接时推送一次当前输入场景状态
        try {
            handler.post { tryDispatchImeVisibilityHint() }
        } catch (e: Throwable) {
            Log.e(TAG, "Error posting initial IME visibility hint", e)
        }
    }

    override fun onDestroy() {
        unregisterShakeSensor()
        super.onDestroy()
        instance = null
        Log.d(TAG, "Accessibility service destroyed")
        DebugLogManager.log("a11y", "service_destroyed")
    }

    private val handler = Handler(Looper.getMainLooper())
    private val sensorManager: SensorManager by lazy(LazyThreadSafetyMode.NONE) {
        getSystemService(SENSOR_SERVICE) as SensorManager
    }
    private val accelerometer: Sensor? by lazy(LazyThreadSafetyMode.NONE) {
        sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    }
    private var shakeSensorRegistered = false
    private val shakeDetector = ShakeRecordingDetector()
    private val prefsOrNull: Prefs? by lazy(LazyThreadSafetyMode.NONE) {
        try {
            Prefs(this)
        } catch (e: Throwable) {
            Log.e(TAG, "Error getting preferences", e)
            null
        }
    }
    private var lastImeSceneActive: Boolean? = null
    private var lastImeWindowVisible: Boolean? = null

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onKeyEvent(event: KeyEvent?): Boolean {
        if (event == null) return false
        if (event.action != KeyEvent.ACTION_DOWN || event.repeatCount != 0) return false
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP &&
            event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN
        ) {
            return false
        }

        val prefs = prefsOrNull ?: return false
        if (!prefs.volumeKeyRecordingEnabled) return false
        val action = volumeKeyActionFor(prefs.volumeKeyRecordingMode, event.keyCode) ?: return false
        if (!isImeSceneActiveForRecordingTrigger()) return false

        dispatchRecordingAction(action)
        return true
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event?.sensor?.type != Sensor.TYPE_ACCELEROMETER) return
        val prefs = prefsOrNull ?: return
        if (!prefs.shakeRecordingEnabled) return

        val values = event.values
        if (values.size < 3) return
        val sensitivity = Prefs.ShakeRecordingSensitivity.fromId(prefs.shakeRecordingSensitivity)
        val trigger = shakeDetector.onAccelerometerSample(
            ax = values[0],
            ay = values[1],
            az = values[2],
            sensitivity = sensitivity
        ) ?: return
        if (!isImeSceneActiveForRecordingTrigger()) return

        shakeDetector.markTriggered()
        if (DebugLogManager.isRecording()) {
            DebugLogManager.log(
                category = "a11y",
                event = "shake_trigger",
                data = mapOf(
                    "sensitivity" to trigger.sensitivityId,
                    "peakG" to trigger.peakG,
                    "reversals" to trigger.reversals,
                    "windowMs" to trigger.windowMs,
                    "peakThresholdG" to sensitivity.peakThresholdG,
                    "minReversals" to sensitivity.minReversals
                )
            )
        }
        dispatchRecordingAction(FloatingAsrService.ACTION_SHAKE_RECORDING_TOGGLE)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun updateShakeSensorRegistration() {
        val shouldRegister = prefsOrNull?.shakeRecordingEnabled == true
        if (shouldRegister && !shakeSensorRegistered) {
            val sensor = accelerometer ?: run {
                Log.w(TAG, "Accelerometer unavailable; shake recording disabled at runtime")
                return
            }
            shakeSensorRegistered = sensorManager.registerListener(
                this,
                sensor,
                SensorManager.SENSOR_DELAY_UI
            )
            if (shakeSensorRegistered) {
                shakeDetector.reset()
            }
        } else if (!shouldRegister) {
            unregisterShakeSensor()
        }
    }

    private fun unregisterShakeSensor() {
        if (!shakeSensorRegistered) return
        sensorManager.unregisterListener(this)
        shakeSensorRegistered = false
        shakeDetector.reset()
    }

    private fun tryDispatchImeVisibilityHint() {
        val prefs = prefsOrNull ?: return
        if (!shouldCheckImeVisibility(prefs)) return

        val active = hasInputConnection()
        maybeDispatchImeWindowHiddenStop(active)
        updateImeVisibilityState(active)
    }

    /**
     * 输入连接结束时通知悬浮录音。
     */
    private fun maybeDispatchImeWindowHiddenStop(winVisible: Boolean) {
        val prev = lastImeWindowVisible
        lastImeWindowVisible = winVisible
        if (prev != true || winVisible) return
        DebugLogManager.logBase(
            category = "a11y",
            event = "ime_window_hidden",
            data = mapOf(
                "prevWinVisible" to true,
                "winVisible" to false
            )
        )
        dispatchRecordingAction(FloatingAsrService.ACTION_IME_WINDOW_HIDDEN_STOP_RECORDING)
    }

    private fun shouldCheckImeVisibility(prefs: Prefs): Boolean {
        // 启用悬浮球、音量键或摇一摇录音时均进行检测：
        // - 开启“仅在键盘显示时显示悬浮球”用于显隐控制（已有逻辑）
        // - 关闭该开关时用于半隐联动（键盘/焦点出现浮现，收起回半隐）
        // - 音量键和摇一摇录音严格依赖同一份 IME 场景状态
        return prefs.floatingAsrEnabled || prefs.volumeKeyRecordingEnabled || prefs.shakeRecordingEnabled
    }

    /**
     * 根据当前状态判断输入法场景是否活跃。
     */
    /**
     * 更新输入法可见性状态，并在状态变化时通知相关服务。
     */
    private fun updateImeVisibilityState(active: Boolean) {
        val prev = lastImeSceneActive
        if (prev == null || prev != active) {
            lastImeSceneActive = active
            notifyFloatingServices(active)
        }
    }

    /**
     * 通知悬浮服务输入法可见性变化。
     */
    private fun notifyFloatingServices(visible: Boolean) {
        try {
            val action = if (visible) FloatingImeHints.ACTION_HINT_IME_VISIBLE else FloatingImeHints.ACTION_HINT_IME_HIDDEN
            try {
                val i = Intent(this, FloatingAsrService::class.java).apply { this.action = action }
                startService(i)
            } catch (e: Throwable) {
                Log.e(TAG, "Error notifying FloatingAsrService", e)
            }
        } catch (e: Throwable) {
            Log.e(TAG, "Error notifying floating services", e)
        }
    }

    private fun isImeSceneActiveForRecordingTrigger(): Boolean {
        val active = hasInputConnection()
        maybeDispatchImeWindowHiddenStop(active)
        updateImeVisibilityState(active)
        return active
    }

    private fun hasInputConnection(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        inputMethod?.currentInputConnection != null

    private fun volumeKeyActionFor(mode: String, keyCode: Int): String? = when (mode) {
        Prefs.VOLUME_KEY_MODE_UP_TOGGLE ->
            if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) FloatingAsrService.ACTION_VOLUME_KEY_TOGGLE else null
        Prefs.VOLUME_KEY_MODE_DOWN_TOGGLE ->
            if (keyCode == KeyEvent.KEYCODE_VOLUME_DOWN) FloatingAsrService.ACTION_VOLUME_KEY_TOGGLE else null
        Prefs.VOLUME_KEY_MODE_UP_START_DOWN_STOP -> when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> FloatingAsrService.ACTION_VOLUME_KEY_START
            KeyEvent.KEYCODE_VOLUME_DOWN -> FloatingAsrService.ACTION_VOLUME_KEY_STOP
            else -> null
        }
        Prefs.VOLUME_KEY_MODE_DOWN_START_UP_STOP -> when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_DOWN -> FloatingAsrService.ACTION_VOLUME_KEY_START
            KeyEvent.KEYCODE_VOLUME_UP -> FloatingAsrService.ACTION_VOLUME_KEY_STOP
            else -> null
        }
        else -> null
    }

    private fun dispatchRecordingAction(action: String) {
        try {
            val i = Intent(this, FloatingAsrService::class.java).apply { this.action = action }
            startService(i)
        } catch (e: Throwable) {
            Log.e(TAG, "Error dispatching recording action", e)
        }
    }

    override fun onInterrupt() {
        // 服务被中断
    }
}
