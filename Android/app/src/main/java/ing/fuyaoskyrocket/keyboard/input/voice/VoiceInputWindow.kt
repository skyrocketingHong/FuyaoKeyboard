// SPDX-License-Identifier: LGPL-2.1-or-later
package ing.fuyaoskyrocket.keyboard.input.voice

import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.*
import android.widget.*
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import ing.fuyaoskyrocket.alwave.view.CapsuleSpectrumView
import ing.fuyaoskyrocket.keyboard.R
import ing.fuyaoskyrocket.keyboard.input.keyboardScrollEdge
import ing.fuyaoskyrocket.keyboard.input.applyKeyboardFont
import ing.fuyaoskyrocket.keyboard.input.bar.KawaiiBarComponent
import ing.fuyaoskyrocket.keyboard.input.bar.ui.ToolButton
import ing.fuyaoskyrocket.keyboard.input.dependency.inputMethodService
import ing.fuyaoskyrocket.keyboard.input.dependency.inputView
import ing.fuyaoskyrocket.keyboard.input.dependency.theme
import ing.fuyaoskyrocket.keyboard.input.keyboard.KeyboardWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindow
import ing.fuyaoskyrocket.keyboard.input.wm.InputWindowManager
import ing.fuyaoskyrocket.keyboard.utils.AppUtil
import kotlinx.coroutines.*
import org.mechdancer.dependency.manager.must
import splitties.dimensions.dp

internal class VoiceInputWindow : InputWindow.ExtendedInputWindow<VoiceInputWindow>(scrollsUnderTitle = true) {
    private val theme by manager.theme()
    private val service by manager.inputMethodService()
    private val host by manager.inputView()
    private val windows: InputWindowManager by manager.must()
    private val bar: KawaiiBarComponent by manager.must()
    private lateinit var transcript: TextView
    private lateinit var scroll: ScrollView
    private var dockInset = 0
    private lateinit var wave: CapsuleSpectrumView
    private lateinit var mic: ToolButton
    private lateinit var accept: TextView
    private lateinit var spinner: ProgressBar
    private var scope: CoroutineScope? = null
    private var audio: Microphone? = null
    private var trace: Trace? = null
    private var result = ""
    private var prepared = false
    private var submitOnStop = false
    @Volatile private var phase = Stage.Checking
    @Volatile private var progress = 0L
    private var activeJob: Job? = null

    override val title get() = context.getString(R.string.voice_input_title)

    private fun label() = TextView(context).apply {
        applyKeyboardFont()
        setTextColor(this@VoiceInputWindow.theme.keyTextColor)
        gravity = Gravity.CENTER
        textSize = 16f
    }

    private fun button(id: Int, action: () -> Unit) = label().apply {
        setText(id)
        isFocusable = true
        val attr = android.util.TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, attr, true)
        setBackgroundResource(attr.resourceId)
        setOnClickListener { action() }
    }

    override fun onCreateView(): View {
        transcript = label().apply {
            textSize = 18f
            setPadding(dp(12), 0, dp(12), 0)
            isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        scroll = ScrollView(context).apply {
            keyboardScrollEdge(titleInsetPx)
            isFillViewport = true
            addView(transcript, MATCH_PARENT, WRAP_CONTENT)
        }
        wave = CapsuleSpectrumView(context).apply {
            isPaused = true
            val style = voicePrefs.panelWave.waveStyle()
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
                style.applyTo(this, this@VoiceInputWindow.theme)
            }
        }
        spinner = ProgressBar(context).apply { isIndeterminate = true }
        mic = ToolButton(context, R.drawable.ic_ms_mic, theme).apply {
            resizeIcon(30)
            isFocusable = true
            setOnClickListener {
                when {
                    audio != null -> stop(false)
                    !prepared -> prepare()
                    !service.canRecord() -> service.requestVoicePermission()
                    else -> record(now())
                }
            }
        }
        accept = button(R.string.voice_confirm) {
            if (audio != null) stop(true) else submit()
        }
        val controls = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            addView(button(android.R.string.cancel) { windows.attachWindow(KeyboardWindow) },
                LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
            addView(mic, dp(64), MATCH_PARENT)
            addView(accept, LinearLayout.LayoutParams(0, MATCH_PARENT, 1f))
        }
        val feedback = FrameLayout(context).apply {
            addView(wave, MATCH_PARENT, MATCH_PARENT)
            addView(spinner, FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        }
        val waveHeight = context.dp(voicePrefs.panelWave.height.getValue().coerceIn(24, 96))
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            addView(feedback, MATCH_PARENT, waveHeight)
            addView(controls, MATCH_PARENT, dp(48))
        }
        return object : FrameLayout(context) {
            init {
                setPadding(dp(12), 0, dp(12), 0)
                addView(scroll, MATCH_PARENT, MATCH_PARENT)
                addView(footer, LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
            }

            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val available = (MeasureSpec.getSize(heightMeasureSpec) - dockInset - titleInsetPx - dp(48)).coerceAtLeast(0)
                val wavePx = minOf(waveHeight, available / 2)
                feedback.layoutParams.height = wavePx
                (footer.layoutParams as LayoutParams).bottomMargin = dockInset
                scroll.setPadding(0, titleInsetPx, 0, dockInset + dp(48) + wavePx)
                super.onMeasure(widthMeasureSpec, heightMeasureSpec)
            }
        }
    }

    override fun onDockInsetChanged(root: View, inset: Int) {
        dockInset = inset
        root.requestLayout()
    }

    override fun onCreateBarExtension() = ToolButton(context, R.drawable.ic_ms_mic_gear, theme).apply {
        contentDescription = context.getString(R.string.voice_settings)
        minimumWidth = dp(48)
        setOnClickListener {
            windows.attachWindow(KeyboardWindow)
            AppUtil.launchMainToVoice(context)
        }
    }

    private fun render(stage: Stage) {
        phase = stage
        val listening = stage == Stage.Listening
        host.showPanelRecording(listening)
        val ready = stage == Stage.Ready || stage == Stage.Confirm
        val preparing = !listening && !ready && stage != Stage.Recognizing
        spinner.isVisible = preparing && audio == null
        wave.isVisible = !spinner.isVisible && voicePrefs.panelWave.spectrum.getValue()
        mic.setIcon(if (listening) R.drawable.ic_ms_stop_circle_filled else R.drawable.ic_ms_mic)
        mic.contentDescription = context.getString(when {
            listening -> R.string.voice_stop
            !prepared -> R.string.voice_prepare
            result.isNotEmpty() -> R.string.voice_again
            else -> R.string.voice_input_title
        })
        mic.isEnabled = listening || ready
        mic.alpha = if (mic.isEnabled) 1f else .45f
        accept.isEnabled = listening || stage == Stage.Confirm
        accept.alpha = if (accept.isEnabled) 1f else .45f
        val text = if (!prepared && stage == Stage.Ready) context.getString(R.string.voice_prepare)
            else context.resources.getStringArray(R.array.voice_stages)[stage.ordinal]
        bar.updateTitle(this, text)
    }

    override fun onAttached() {
        val start = now()
        val session = CoroutineScope(service.lifecycleScope.coroutineContext + SupervisorJob(service.lifecycleScope.coroutineContext.job))
        scope = session
        prepared = false
        activeJob = session.launch {
            yield() // InputWindowManager installs the title and active window after onAttached.
            render(Stage.Checking)
            try {
                val device = voicePrefs.device.getValue()
                val (ready, bytes) = withContext(Dispatchers.IO) {
                    VoiceRuntime.files.run { ready(device) to downloadBytes(device) }
                }
                prepared = ready
                if (!service.voiceActive()) return@launch windows.attachWindow(KeyboardWindow)
                when {
                    !prepared -> {
                        render(Stage.Ready)
                        val download = if (bytes > 0) context.getString(R.string.voice_download_size, bytes.mib()) else ""
                        transcript.text = context.getString(R.string.voice_prepare_hint, download)
                    }
                    !service.canRecord() -> {
                        render(Stage.Ready)
                        transcript.setText(R.string.voice_permission)
                        service.requestVoicePermission()
                    }
                    else -> record(start)
                }
            } catch (e: Exception) { showFailure(e) }
        }
    }

    private fun prepare() {
        if (activeJob?.isActive == true || !service.voiceActive()) return
        render(Stage.Checking)
        val start = now()
        progress = 0
        activeJob = scope?.launch {
            val ticker = launch {
                while (isActive) {
                    transcript.text = context.getString(R.string.voice_elapsed, (elapsed(start) / 1000).toInt()) +
                        if (phase == Stage.Downloading) "  ${progress / 1048576} MiB" else ""
                    delay(500)
                }
            }
            try {
                val trace = Trace(Action.Prepare, voicePrefs.choice(), start)
                VoiceRuntime.manage(Action.Prepare, trace) { stage, bytes ->
                    progress = bytes
                    if (stage != phase) launch { render(stage) }
                }
                prepared = true
                transcript.text = trace.record.fallback?.let { context.fallbackLabel(it) }.orEmpty()
                render(Stage.Ready)
            } catch (e: Exception) { showFailure(e) }
            finally { ticker.cancel() }
        }
    }

    private fun record(start: Long) {
        if (audio != null || !service.voiceActive()) return
        submitOnStop = false
        result = ""
        transcript.text = ""
        trace = null
        val choice = voicePrefs.choice()
        val measure = Trace(Action.Dictate, choice, start)
        val input = Microphone(service, wave, measure)
        audio = input
        render(Stage.Loading)
        activeJob = scope?.launch {
            try {
                result = VoiceRuntime.exclusive(measure) {
                    input.run(choice, { stage ->
                        launch { if (audio === input && phase != Stage.Recognizing) render(stage) }
                    }) { words, interim ->
                        launch {
                            if (audio === input) {
                                transcript.text = words
                                transcript.alpha = if (interim) .82f else 1f
                                scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
                            }
                        }
                    }
                }
                audio = null
                trace = measure
                transcript.text = result
                transcript.alpha = 1f
                render(Stage.Confirm)
                if (submitOnStop || voicePrefs.autoCommit.getValue()) submit()
            } catch (e: Exception) {
                audio = null
                showFailure(e)
            }
        }
    }

    fun stopFromDock(): Boolean {
        if (phase != Stage.Listening || audio == null) return false
        stop(false)
        return true
    }

    private fun stop(confirm: Boolean) {
        submitOnStop = confirm
        audio?.stop()
        render(Stage.Recognizing)
    }

    private fun submit() {
        if (phase != Stage.Confirm || result.isEmpty() || !service.voiceActive()) return
        render(Stage.Recognizing)
        scope?.launch {
            val start = now()
            val sent = withTimeoutOrNull(5000) { service.submitVoice(result) } == true
            if (sent) {
                trace?.let { VoiceRuntime.submitted(it, start) }
                windows.attachWindow(KeyboardWindow)
            } else {
                Toast.makeText(context, R.string.voice_delivery_failed, Toast.LENGTH_SHORT).show()
                service.endVoice()
                windows.attachWindow(KeyboardWindow)
            }
        }
    }

    private fun showFailure(e: Exception) {
        val problem = e.problem(Problem.Audio)
        if (problem in listOf(Problem.Htp, Problem.Cpu, Problem.Integrity)) prepared = false
        transcript.alpha = 1f
        transcript.text = context.problemLabel(problem)
        render(Stage.Ready)
    }

    override fun onDetached() {
        host.showPanelRecording(false)
        (windows.getEssentialWindow(KeyboardWindow) as KeyboardWindow).resumeAfterVoice = service.hasVoiceTarget()
        service.endVoice()
        audio?.stop()
        scope?.cancel()
        scope = null
        audio = null
        activeJob = null
        wave.reset()
        result = ""
        trace = null
        transcript.text = ""
    }
}
