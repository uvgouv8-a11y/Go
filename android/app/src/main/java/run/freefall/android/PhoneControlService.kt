package run.freefall.android

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.hardware.HardwareBuffer
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.Executor

class PhoneControlService : AccessibilityService() {
    companion object {
        @Volatile var active: PhoneControlService? = null
            private set
    }
    override fun onServiceConnected() { super.onServiceConnected(); active = this }
    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (active === this) active = null
        return super.onUnbind(intent)
    }
    override fun onDestroy() { if (active === this) active = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    fun captureScreen(callback: (Result<Bitmap>) -> Unit) {
        if (android.os.Build.VERSION.SDK_INT < 30) {
            callback(Result.failure(IllegalStateException("يلزم Android 11 أو أحدث."))); return
        }
        takeScreenshot(Display.DEFAULT_DISPLAY, Executor { it.run() }, object : TakeScreenshotCallback {
            override fun onSuccess(screenshot: ScreenshotResult) {
                try {
                    val buffer: HardwareBuffer = screenshot.hardwareBuffer
                    val hardwareBitmap = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                    val bitmap = hardwareBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                    buffer.close(); hardwareBitmap?.recycle()
                    if (bitmap == null) callback(Result.failure(IllegalStateException("تعذر تحويل لقطة الشاشة.")))
                    else callback(Result.success(bitmap))
                } catch (error: Exception) { callback(Result.failure(error)) }
            }
            override fun onFailure(errorCode: Int) {
                callback(Result.failure(IllegalStateException("فشل التقاط الشاشة (رمز $errorCode).")))
            }
        })
    }

    fun performStep(action: org.json.JSONObject): Result<String> {
        return try {
            when (action.optString("action")) {
                "tap" -> gesture(action.optDouble("x").toFloat(), action.optDouble("y").toFloat(), null, null, 80).getOrThrow()
                "long_press" -> gesture(action.optDouble("x").toFloat(), action.optDouble("y").toFloat(), null, null, 900).getOrThrow()
                "swipe", "scroll" -> gesture(action.optDouble("x").toFloat(), action.optDouble("y").toFloat(),
                    action.optDouble("x2").toFloat(), action.optDouble("y2").toFloat(), 450).getOrThrow()
                "type_text" -> {
                    val node = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                        ?: return Result.failure(IllegalStateException("اضغط أولاً داخل مربع الكتابة المطلوب."))
                    if (node.isPassword || !node.isEditable) {
                        node.recycle()
                        return Result.failure(IllegalStateException("لن أكتب في حقل كلمة مرور أو حقل غير قابل للتحرير."))
                    }
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, action.optString("text"))
                    }
                    val ok = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
                    node.recycle()
                    if (!ok) return Result.failure(IllegalStateException("لم يسمح الحقل بإدخال النص."))
                }
                "back" -> if (!performGlobalAction(GLOBAL_ACTION_BACK))
                    return Result.failure(IllegalStateException("تعذر الرجوع."))
                "home" -> if (!performGlobalAction(GLOBAL_ACTION_HOME))
                    return Result.failure(IllegalStateException("تعذر فتح الشاشة الرئيسية."))
                "open_app" -> {
                    val name = action.optString("app").ifBlank { action.optString("text") }.trim()
                    if (name.isBlank()) return Result.failure(IllegalStateException("لم يحدد المساعد اسم التطبيق."))
                    val matches = packageManager.getInstalledApplications(0).mapNotNull { info ->
                        val label = packageManager.getApplicationLabel(info).toString()
                        val launch = packageManager.getLaunchIntentForPackage(info.packageName)
                        if (launch != null && label.contains(name, ignoreCase = true)) Pair(label, launch) else null
                    }
                    val intent = (matches.firstOrNull { it.first.equals(name, ignoreCase = true) } ?: matches.firstOrNull())?.second
                        ?: return Result.failure(IllegalStateException("لم أجد تطبيقاً بهذا الاسم: $name"))
                    intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK); startActivity(intent)
                }
                else -> return Result.failure(IllegalArgumentException("لا يمكن تنفيذ هذا النوع من الخطوات."))
            }
            Result.success("تم تنفيذ الخطوة.")
        } catch (error: Exception) { Result.failure(error) }
    }

    private fun gesture(x: Float, y: Float, x2: Float?, y2: Float?, durationMs: Long): Result<String> {
        val maxX = (resources.displayMetrics.widthPixels - 1).coerceAtLeast(0).toFloat()
        val maxY = (resources.displayMetrics.heightPixels - 1).coerceAtLeast(0).toFloat()
        val path = Path().apply {
            moveTo(x.coerceIn(0f, maxX), y.coerceIn(0f, maxY))
            if (x2 != null && y2 != null) lineTo(x2.coerceIn(0f, maxX), y2.coerceIn(0f, maxY))
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val submitted = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
        return if (submitted) Result.success("تم إرسال الحركة للشاشة.")
        else Result.failure(IllegalStateException("رفض Android تنفيذ اللمسة."))
    }
}