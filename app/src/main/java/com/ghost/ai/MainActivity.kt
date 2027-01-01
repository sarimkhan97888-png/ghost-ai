package com.ghost.ai

import android.Manifest
import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.text.InputType
import android.text.TextUtils
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

/** Plain framework Activity: no AppCompat dependency. */
class MainActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val gemini = GeminiClient()
    private var keyVisible = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var teacher: SpeechRecognizer? = null
    private val heard = LinkedHashSet<String>()
    private var teachRound = 0
    private var teachHits = 0

    private fun <T : View> v(id: Int): T = findViewById(id)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        v<CoreView>(R.id.core).tiltEnabled = true
        tts = TextToSpeech(applicationContext) { ttsReady = it == TextToSpeech.SUCCESS }

        v<Button>(R.id.btnPower).setOnClickListener { onPower() }
        setUpListening()
        setUpVoice()
        setUpKey()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onPause() {
        GhostPrefs.setAddress(this, v<EditText>(R.id.etAddress).text.toString())
        if (teacher != null) finishTeaching(getString(R.string.teach_idle))
        super.onPause()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        tts?.shutdown()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
        when (requestCode) {
            REQ_MIC -> {
                if (!granted && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
                    toast("Enable Microphone in app settings")
                    openAppSettings()
                }
                refresh()
            }
            // The assistant works without notifications, so start either way.
            REQ_NOTIFICATIONS -> start()
        }
    }

    // ------------------------------------------------------------------ listening

    private fun setUpListening() {
        v<Switch>(R.id.switchWake).apply {
            isChecked = GhostPrefs.isWakeEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, on -> GhostPrefs.setWakeEnabled(this@MainActivity, on) }
        }
        val etName = v<EditText>(R.id.etName)
        val setName = {
            val typed = etName.text.toString().trim()
            if (typed.length >= 2) {
                rename(typed)
                etName.setText("")
                hideKeyboard(etName)
            } else {
                toast("Use at least two letters")
            }
        }
        v<Button>(R.id.btnSetName).setOnClickListener { setName() }
        etName.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) setName()
            action == EditorInfo.IME_ACTION_DONE
        }
        v<Button>(R.id.btnTeach).setOnClickListener { startTeaching() }
        v<Button>(R.id.btnForget).setOnClickListener {
            GhostPrefs.setLearned(this, emptySet())
            refresh()
        }
    }

    private fun rename(name: String) {
        GhostPrefs.setName(this, name)
        refresh()
    }

    /** A row of selectable chips. [equal] stretches them across the width. */
    private fun chips(row: LinearLayout, labels: List<String>, selected: Int, equal: Boolean, onPick: (Int) -> Unit) {
        row.removeAllViews()
        val d = resources.displayMetrics.density
        labels.forEachIndexed { i, label ->
            val chip = TextView(this).apply {
                text = label
                gravity = android.view.Gravity.CENTER
                textSize = 14f
                typeface = resources.getFont(R.font.sans_medium)
                setTextColor(getColor(if (i == selected) R.color.text else R.color.text_dim))
                setBackgroundResource(R.drawable.bg_chip)
                isSelected = i == selected
                isFocusable = true
                setPadding((16 * d).toInt(), 0, (16 * d).toInt(), 0)
                setOnClickListener { onPick(i) }
            }
            val params = LinearLayout.LayoutParams(
                if (equal) 0 else LinearLayout.LayoutParams.WRAP_CONTENT,
                (48 * d).toInt(),
                if (equal) 1f else 0f
            )
            if (i > 0) params.marginStart = (8 * d).toInt()
            row.addView(chip, params)
        }
    }

    // ------------------------------------------------------------------ teaching

    private fun startTeaching() {
        if (!hasMic()) {
            requestMic()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            toast("Speech recognition is not available on this phone")
            return
        }
        GhostOverlayService.instance?.pauseForTeaching(true)
        heard.clear()
        teachRound = 0
        teachHits = 0
        v<Button>(R.id.btnTeach).isEnabled = false
        teachNext()
    }

    private fun teachNext() {
        teacher?.destroy()
        teachRound++
        v<TextView>(R.id.tvTeach).text = getString(R.string.teach_say, GhostPrefs.name(this), teachRound)
        v<CoreView>(R.id.core).mode = CoreView.Mode.LISTENING
        v<android.widget.ScrollView>(R.id.scroll).keepScreenOn = true

        val recognizer = SpeechRecognizer.createSpeechRecognizer(this)
        teacher = recognizer
        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onRmsChanged(rmsdB: Float) {
                v<CoreView>(R.id.core).setLevel((rmsdB + 2f) / 12f)
            }

            override fun onResults(results: Bundle?) {
                val top = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull().orEmpty().trim().lowercase(Locale.ROOT)
                record(top)
            }

            override fun onError(error: Int) = record("")
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
        GhostPrefs.language(this).takeIf { it.isNotEmpty() }
            ?.let { intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
        recognizer.startListening(intent)
    }

    private fun record(text: String) {
        if (teacher == null) return
        // Only short phrases: a whole sentence would make a useless wake word.
        if (text.isNotEmpty() && text.split(" ").size <= 3) {
            if (WakeWord.match(text, GhostPrefs.name(this)) != null) teachHits++ else heard.add(text)
        }
        if (teachRound < 3) {
            handler.postDelayed({ if (teacher != null) teachNext() }, 500L)
            return
        }
        if (heard.isNotEmpty()) GhostPrefs.setLearned(this, GhostPrefs.learned(this) + heard)
        val message = when {
            heard.isNotEmpty() -> getString(R.string.teach_learned, GhostPrefs.learned(this).joinToString(", "))
            teachHits > 0 -> getString(R.string.teach_done)
            else -> getString(R.string.teach_failed)
        }
        finishTeaching(message)
    }

    private fun finishTeaching(message: String) {
        teacher?.destroy()
        teacher = null
        v<Button>(R.id.btnTeach).isEnabled = true
        v<android.widget.ScrollView>(R.id.scroll).keepScreenOn = false
        GhostOverlayService.instance?.pauseForTeaching(false)
        refresh()
        v<TextView>(R.id.tvTeach).text = message
    }

    // ------------------------------------------------------------------ voice

    private fun setUpVoice() {
        v<EditText>(R.id.etAddress).setText(GhostPrefs.address(this))
        val speed = v<SeekBar>(R.id.seekSpeed)
        val pitch = v<SeekBar>(R.id.seekPitch)
        // 0..100 maps to 0.5x..1.5x.
        speed.progress = ((GhostPrefs.speechRate(this) - 0.5f) * 100).toInt()
        pitch.progress = ((GhostPrefs.speechPitch(this) - 0.5f) * 100).toInt()
        speed.contentDescription = getString(R.string.label_speed)
        pitch.contentDescription = getString(R.string.label_pitch)
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) {
                    GhostPrefs.setSpeech(this@MainActivity, 0.5f + speed.progress / 100f, 0.5f + pitch.progress / 100f)
                }
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        }
        speed.setOnSeekBarChangeListener(listener)
        pitch.setOnSeekBarChangeListener(listener)
        v<Switch>(R.id.switchSounds).apply {
            isChecked = GhostPrefs.soundsEnabled(this@MainActivity)
            setOnCheckedChangeListener { _, on -> GhostPrefs.setSoundsEnabled(this@MainActivity, on) }
        }
        v<Button>(R.id.btnTestVoice).setOnClickListener {
            val engine = tts
            if (engine == null || !ttsReady) {
                toast("The phone's voice engine is not ready")
                return@setOnClickListener
            }
            GhostPrefs.setAddress(this, v<EditText>(R.id.etAddress).text.toString())
            engine.setLanguage(Locale("en", "IN"))
            engine.setSpeechRate(GhostPrefs.speechRate(this))
            engine.setPitch(GhostPrefs.speechPitch(this))
            val line = getString(
                R.string.voice_sample,
                GhostPrefs.address(this).ifEmpty { "there" },
                GhostPrefs.name(this)
            )
            engine.speak(line, TextToSpeech.QUEUE_FLUSH, null, "sample")
        }
    }

    // ------------------------------------------------------------------ API key

    private fun setUpKey() {
        val field = v<EditText>(R.id.etApiKey)
        v<Button>(R.id.btnShowKey).setOnClickListener {
            keyVisible = !keyVisible
            field.inputType = InputType.TYPE_CLASS_TEXT or
                if (keyVisible) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                else InputType.TYPE_TEXT_VARIATION_PASSWORD
            field.setSelection(field.text.length)
            (it as Button).setText(if (keyVisible) R.string.btn_hide else R.string.btn_show)
        }
        v<Button>(R.id.btnSaveKey).setOnClickListener { saveKey(true) }
        field.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) saveKey(true)
            action == EditorInfo.IME_ACTION_DONE
        }
        v<Button>(R.id.btnTestKey).setOnClickListener { button ->
            saveKey(false)
            val key = GhostPrefs.getApiKey(this)
            if (key.isBlank()) {
                toast(getString(R.string.key_empty_toast))
                return@setOnClickListener
            }
            val status = v<TextView>(R.id.tvKeyStatus)
            status.setText(R.string.key_testing)
            button.isEnabled = false
            scope.launch {
                val problem = gemini.checkKey(key)
                status.text = problem ?: getString(R.string.key_ok)
                status.setTextColor(getColor(if (problem == null) R.color.ok else R.color.danger))
                button.isEnabled = true
            }
        }
        v<Button>(R.id.btnGetKey).setOnClickListener {
            open(Intent(Intent.ACTION_VIEW, Uri.parse("https://aistudio.google.com/apikey")))
        }
    }

    private fun saveKey(tellIfEmpty: Boolean) {
        val field = v<EditText>(R.id.etApiKey)
        val key = field.text.toString().trim()
        if (key.isEmpty()) {
            if (tellIfEmpty) toast(getString(R.string.key_empty_toast))
            return
        }
        GhostPrefs.saveApiKey(this, key)
        field.setText("")
        hideKeyboard(field)
        toast(getString(R.string.key_saved_toast))
        refresh()
    }

    // ------------------------------------------------------------------ start and stop

    private fun onPower() {
        if (GhostOverlayService.running) {
            GhostOverlayService.stop(this)
            handler.postDelayed({ refresh() }, 300L)
            return
        }
        saveKey(false)
        if (!GhostPrefs.hasApiKey(this)) {
            toast(getString(R.string.hint_no_key))
            scrollTo(R.id.panelKey)
            return
        }
        val missing = missingPermissions()
        if (missing.isNotEmpty()) {
            toast(getString(R.string.hint_missing, missing.joinToString(", ")))
            scrollTo(R.id.panelSetup)
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIFICATIONS)
            return
        }
        start()
    }

    private fun scrollTo(id: Int) {
        v<android.widget.ScrollView>(R.id.scroll).smoothScrollTo(0, v<View>(id).top)
    }

    private fun start() {
        try {
            GhostOverlayService.start(this)
        } catch (e: Exception) {
            toast("Could not start: ${e.message}")
            return
        }
        handler.postDelayed({ refresh() }, 600L)
        // Move out of the way so the dial floats over the home screen.
        handler.postDelayed({ moveTaskToBack(true) }, 900L)
    }

    // ------------------------------------------------------------------ state

    private fun refresh() {
        val name = GhostPrefs.name(this)
        v<TextView>(R.id.tvName).text = name
        v<TextView>(R.id.tvExample).text = getString(R.string.example, name)

        val names = (WakeWord.PRESETS + name).distinctBy { it.lowercase() }
        chips(v(R.id.nameChips), names, names.indexOfFirst { it.equals(name, true) }, false) { rename(names[it]) }

        val matching = GhostPrefs.matching(this)
        chips(v(R.id.segMatch), listOf("Strict", "Normal", "Loose"), matching.ordinal, true) {
            GhostPrefs.setMatching(this, WakeWord.Matching.values()[it])
            refresh()
        }
        v<TextView>(R.id.tvMatchNote).setText(
            when (matching) {
                WakeWord.Matching.STRICT -> R.string.match_note_strict
                WakeWord.Matching.NORMAL -> R.string.match_note_normal
                WakeWord.Matching.LOOSE -> R.string.match_note_loose
            }
        )
        val tags = listOf("", "hi-IN", "en-IN")
        chips(v(R.id.segLanguage), listOf("Phone’s", "Hindi", "English"), tags.indexOf(GhostPrefs.language(this)), true) {
            GhostPrefs.setLanguage(this, tags[it])
            refresh()
        }

        val learned = GhostPrefs.learned(this)
        v<View>(R.id.btnForget).visibility = if (learned.isEmpty()) View.GONE else View.VISIBLE
        v<TextView>(R.id.tvTeach).text =
            if (learned.isEmpty()) getString(R.string.teach_idle)
            else getString(R.string.teach_learned, learned.joinToString(", "))

        val key = GhostPrefs.getApiKey(this)
        v<TextView>(R.id.tvKeyStatus).apply {
            text = if (key.isBlank()) getString(R.string.key_status_none)
            else getString(R.string.key_status_saved, GhostPrefs.maskedKey(key))
            setTextColor(getColor(R.color.text_muted))
        }

        bindPermission(R.id.cardMic, R.string.perm_mic_title, R.string.perm_mic_desc, hasMic()) { requestMic() }
        bindPermission(R.id.cardOverlay, R.string.perm_overlay_title, R.string.perm_overlay_desc, Settings.canDrawOverlays(this)) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        bindPermission(R.id.cardAccessibility, R.string.perm_acc_title, R.string.perm_acc_desc, hasAccessibility()) {
            open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            toast("Find \"Ghost AI\" and turn it on")
        }
        val missing = missingPermissions()
        v<View>(R.id.panelSetup).visibility = if (missing.isEmpty()) View.GONE else View.VISIBLE

        val running = GhostOverlayService.running
        v<CoreView>(R.id.core).mode = if (running) CoreView.Mode.IDLE else CoreView.Mode.OFF
        v<TextView>(R.id.tvState).setText(if (running) R.string.state_on else R.string.state_off)
        v<View>(R.id.stateDot).backgroundTintList =
            ColorStateList.valueOf(getColor(if (running) R.color.ok else R.color.text_muted))
        v<Button>(R.id.btnPower).text = getString(if (running) R.string.btn_stop else R.string.btn_start, name)
        v<TextView>(R.id.tvHint).text = when {
            key.isBlank() -> getString(R.string.hint_no_key)
            missing.isNotEmpty() -> getString(R.string.hint_missing, missing.joinToString(", "))
            else -> getString(R.string.hint_ready)
        }
    }

    private fun bindPermission(id: Int, title: Int, desc: Int, granted: Boolean, onAllow: () -> Unit) {
        val row = v<View>(id)
        row.findViewById<TextView>(R.id.permTitle).setText(title)
        row.findViewById<TextView>(R.id.permDesc).setText(desc)
        row.findViewById<View>(R.id.permDot).backgroundTintList =
            ColorStateList.valueOf(getColor(if (granted) R.color.ok else R.color.gold))
        row.findViewById<Button>(R.id.permButton).apply {
            setText(if (granted) R.string.btn_granted else R.string.btn_enable)
            isEnabled = !granted
            alpha = if (granted) 0.5f else 1f
            setOnClickListener { onAllow() }
        }
    }

    // ------------------------------------------------------------------ helpers

    private fun hasMic(): Boolean =
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun requestMic() = requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)

    private fun hasAccessibility(): Boolean {
        if (GhostAccessibilityService.isConnected()) return true
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val expected = ComponentName(this, GhostAccessibilityService::class.java)
        val splitter = TextUtils.SimpleStringSplitter(':')
        splitter.setString(enabled)
        while (splitter.hasNext()) {
            if (ComponentName.unflattenFromString(splitter.next()) == expected) return true
        }
        return false
    }

    private fun missingPermissions(): List<String> {
        val missing = ArrayList<String>(3)
        if (!hasMic()) missing.add(getString(R.string.perm_mic_title))
        if (!Settings.canDrawOverlays(this)) missing.add(getString(R.string.perm_overlay_title))
        if (!hasAccessibility()) missing.add(getString(R.string.perm_acc_title))
        return missing
    }

    private fun open(intent: Intent) {
        try {
            startActivity(intent)
        } catch (e: Exception) {
            openAppSettings()
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
        }
    }

    private fun hideKeyboard(view: View) {
        view.clearFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_SHORT).show()

    private companion object {
        const val REQ_MIC = 101
        const val REQ_NOTIFICATIONS = 102
    }
}
