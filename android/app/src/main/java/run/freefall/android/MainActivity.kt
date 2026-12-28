package run.freefall.android

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale

/** Voice-first Android command router. Arabic recognition uses the device speech service. */
class MainActivity : Activity() {
    private lateinit var commandInput: EditText
    private lateinit var statusView: TextView
    private lateinit var listenButton: Button
    private var speechRecognizer: SpeechRecognizer? = null
    private var listening = false
    private val handler = Handler(Looper.getMainLooper())
    companion object { private const val AUDIO_PERMISSION = 8101 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildInterface()
        refreshAccessStatus()
    }

    private fun buildInterface() {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(18), dp(18), dp(28))
            layoutDirection = ViewGroup.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(root)
        setContentView(scroll)
        root.addView(text("Freefall Voice على Android", 25f, true))
        root.addView(text("قل الأمر بصوتك، وسيحاول الهاتف تنفيذه مباشرة دون كمبيوتر أو مفتاح API. النسخة الحالية تنفذ الأوامر الأساسية محلياً.", 15f, false))
        root.addView(text("١) تفعيل التحكم", 18f, true))
        root.addView(text("فعّل خدمة إمكانية الوصول حتى يستطيع التطبيق تنفيذ الرجوع واللمس والكتابة.", 14f, false))
        root.addView(button("فتح إعدادات إمكانية الوصول") { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) })
        root.addView(text("٢) الأوامر الصوتية", 18f, true))
        listenButton = button("🎙 ابدأ الاستماع المستمر") { startListeningSession() }
        root.addView(listenButton)
        root.addView(button("إيقاف الاستماع") { stopListeningSession("تم إيقاف الاستماع.") })
        root.addView(text("اترك شاشة Freefall مفتوحة أثناء قول الأوامر. بعد سماع الأمر ينفذه تلقائياً إذا كان من الأوامر المدعومة.", 13f, false))
        root.addView(text("أمثلة للأوامر المدعومة", 18f, true))
        root.addView(text("• افتح واتساب\n• افتح يوتيوب\n• ارجع\n• الشاشة الرئيسية\n• انزل / اطلع\n• اكتب صباح الخير (بعد وضع المؤشر داخل مربع كتابة)", 14f, false))
        root.addView(text("أو اكتب الأمر هنا", 18f, true))
        commandInput = EditText(this).apply {
            hint = "مثال: افتح الإعدادات"; textSize = 16f
            layoutDirection = ViewGroup.LAYOUT_DIRECTION_RTL; setSingleLine(true)
        }
        root.addView(commandInput)
        root.addView(button("تنفيذ الأمر المكتوب") { handleCommand(commandInput.text.toString()) })
        root.addView(text("الحالة", 18f, true))
        statusView = text("جارٍ فحص الأذونات…", 14f, false)
        root.addView(statusView)
        root.addView(text("حدود مهمة: لا يعمل ككلمة تنبيه دائمة في الخلفية. افتح Freefall وابدأ الاستماع. عند فتح تطبيق آخر قد يتوقف التعرف الصوتي حسب إصدار Android والشركة المصنّعة. إرسال الرسائل، الشراء، الحذف، والمدفوعات لا تُنفذ تلقائياً. أوامر الشاشة المعقدة وفهم الصور تحتاج إصداراً لاحقاً بمحرك ذكاء اصطناعي متوافق.", 12f, false))
    }

    private fun startListeningSession() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) { toast("التعرف على الصوت غير متاح على هذا الهاتف."); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), AUDIO_PERMISSION); return
        }
        if (PhoneControlService.active == null) {
            toast("فعّل خدمة إمكانية الوصول أولاً.")
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); return
        }
        listening = true; listenButton.isEnabled = false
        createRecognizerIfNeeded()
        setStatus("أنا أسمعك الآن. قل أمراً قصيراً…")
        listenOnce()
    }

    private fun createRecognizerIfNeeded() {
        if (speechRecognizer != null) return
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this).also { recognizer ->
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) { setStatus("اتكلم الآن…") }
                override fun onBeginningOfSpeech() { setStatus("سمعت صوتك، أكمل الأمر…") }
                override fun onRmsChanged(rmsdB: Float) = Unit
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { setStatus("جارٍ فهم الأمر…") }
                override fun onError(error: Int) {
                    if (!listening) return
                    setStatus("لم ألتقط الأمر بوضوح. حاول مرة أخرى…")
                    handler.postDelayed({ if (listening) listenOnce() }, 700)
                }
                override fun onResults(results: Bundle?) {
                    if (!listening) return
                    val phrase = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                    if (phrase.isNotBlank()) handleCommand(phrase)
                    handler.postDelayed({ if (listening) listenOnce() }, 1100)
                }
                override fun onPartialResults(partialResults: Bundle?) = Unit
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
        }
    }

    private fun listenOnce() {
        if (!listening) return
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        try { speechRecognizer?.startListening(intent) }
        catch (e: Exception) { setStatus("تعذر بدء الاستماع: ${e.message}") }
    }

    private fun handleCommand(raw: String) {
        val phrase = raw.trim().replace(Regex("\\s+"), " ")
        if (phrase.isBlank()) return
        commandInput.setText(phrase)
        val action = parseCommand(phrase)
        if (action == null) { setStatus("لم أفهم الأمر: «$phrase». جرّب أحد الأمثلة الظاهرة."); return }
        val service = PhoneControlService.active
        if (service == null) { setStatus("خدمة إمكانية الوصول غير مفعّلة."); return }
        setStatus("نفّذ الأمر: $phrase")
        service.performStep(action).onSuccess { setStatus("تم التنفيذ: $phrase") }
            .onFailure { error -> setStatus("لم يتم التنفيذ: ${error.message ?: "خطأ غير معروف"}") }
    }

    private fun parseCommand(input: String): JSONObject? {
        val s = input.lowercase(Locale("ar", "EG")).trim()
        return when {
            s == "ارجع" || s == "رجوع" || s == "للخلف" || s == "ارجع للخلف" -> JSONObject().put("action", "back")
            s.contains("الشاشة الرئيسية") || s == "الرئيسية" || s == "افتح الرئيسية" -> JSONObject().put("action", "home")
            s == "انزل" || s == "انزل لتحت" || s == "مرر لتحت" || s == "اسكرول لتحت" -> scrollAction(true)
            s == "اطلع" || s == "اطلع لفوق" || s == "مرر لفوق" || s == "اسكرول لفوق" -> scrollAction(false)
            s.startsWith("افتح ") -> JSONObject().put("action", "open_app").put("app", input.substringAfter("افتح ").trim())
            s.startsWith("شغل ") -> JSONObject().put("action", "open_app").put("app", input.substringAfter("شغل ").trim())
            s.startsWith("اكتب ") -> JSONObject().put("action", "type_text").put("text", input.substringAfter("اكتب ").trim())
            else -> null
        }
    }

    private fun scrollAction(down: Boolean): JSONObject {
        val x = resources.displayMetrics.widthPixels / 2
        val centerY = resources.displayMetrics.heightPixels / 2
        val delta = (resources.displayMetrics.heightPixels * 0.35).toInt()
        return JSONObject().put("action", "scroll").put("x", x)
            .put("y", if (down) centerY + delta else centerY - delta)
            .put("x2", x).put("y2", if (down) centerY - delta else centerY + delta)
    }

    private fun stopListeningSession(message: String) {
        listening = false; handler.removeCallbacksAndMessages(null)
        try { speechRecognizer?.stopListening() } catch (_: Exception) {}
        if (::listenButton.isInitialized) listenButton.isEnabled = true
        setStatus(message)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == AUDIO_PERMISSION && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) startListeningSession()
        else if (requestCode == AUDIO_PERMISSION) toast("يلزم إذن الميكروفون للأوامر الصوتية.")
    }
    override fun onResume() { super.onResume(); if (::statusView.isInitialized) refreshAccessStatus() }
    private fun refreshAccessStatus() {
        val expected = ComponentName(this, PhoneControlService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?.split(':')?.any { it.equals(expected, ignoreCase = true) } == true
        if (enabled) setStatus("التحكم مفعّل. اضغط «ابدأ الاستماع المستمر».")
        else setStatus("فعّل خدمة إمكانية الوصول أولاً.")
    }
    private fun text(value: String, size: Float, bold: Boolean) = TextView(this).apply {
        text = value; textSize = size; setTextColor(0xFF202124.toInt())
        if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(8), 0, dp(6))
    }
    private fun button(label: String, action: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setOnClickListener { action() }
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(5); bottomMargin = dp(5) }
    }
    private fun setStatus(value: String) { if (::statusView.isInitialized) statusView.text = value }
    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    override fun onDestroy() {
        stopListeningSession("تم إغلاق التطبيق.")
        speechRecognizer?.destroy(); speechRecognizer = null
        super.onDestroy()
    }
}