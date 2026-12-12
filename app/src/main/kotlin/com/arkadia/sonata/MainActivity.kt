package com.arkadia.sonata

import android.Manifest
import android.content.ComponentName
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.arkadia.sonata.databinding.ActivityMainBinding
import com.arkadia.sonata.data.DocumentTitle
import com.arkadia.sonata.data.Narration
import com.arkadia.sonata.data.SonataStore
import com.arkadia.sonata.engine.NarrationOutcome
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The whole application, on one screen.
 *
 * Text in, speech out. The screen is organised around the five questions a
 * listening user has — what am I reading, what is happening, how do I control it,
 * which voice is this, how do I keep listening while I do something else — rather
 * than around the app's internal structure. Voice, speed and the rest are one
 * quiet row or behind More; there is no second screen, because the previous split
 * asked the user to configure a backend URL before the neural voice would work,
 * and configuration the app can carry itself ([BackendConfig]) is not a setting.
 *
 * The mini-player is the in-app half of the floating player: once a read is under
 * way, playback controls stay reachable instead of scrolling out of view.
 */
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var prefs: Prefs

    private var speechService: SpeechService? = null
    private var bound = false

    /** Drives the progress read while a segmented read is playing. */
    private val ticker = Handler(Looper.getMainLooper())
    private var tickerRunning = false

    /** The passage currently being read, as dispatched. */
    private var readingPassage = ""

    private var lastCheckpointAt = 0L

    /**
     * The read's own facts, which the engine cannot report.
     *
     * When a read finishes the engine is idle again and the service stops itself,
     * so "finished", "failed" and "never started" are the same engine state. These
     * three flags are what let the screen tell them apart — see [PlaybackPhase].
     */
    private var readPreparing = false
    private var readCompleted = false
    private var readFailure: String? = null

    /**
     * When the wait recorded by [readPreparing] began.
     *
     * Read only while [readPreparing] is true, so the sites that clear the flag do
     * not have to clear this too — a stale instant cannot produce a phase, because
     * [PlaybackPhasePolicy.decide] consults `preparing` first.
     */
    private var preparingSince = 0L

    /**
     * The offline engine, built on the first save and released with the screen.
     *
     * Before this field, [EngineFactory] was constructible but nothing in the app
     * called it, so no user action could produce a stored narration. It is built
     * lazily so that opening the app costs nothing until the user asks for a file.
     */
    private var narrationEngine: EngineFactory.Wired? = null

    /** Runs the save off the main thread; cancelled when the screen goes away. */
    private val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var savingNarration = false

    /** The library's read path. Built on first use, never per row. */
    private var libraryStore: SonataStore? = null

    /** Plays a saved narration. Separate from the streaming read's own player. */
    private val libraryPlayer = AndroidAudioPlayer()

    /** Runs the library read off the main thread; cancelled with the screen. */
    private val libraryScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    /**
     * Files that exist but would not decode, for this session only.
     *
     * A file that failed once will fail again, so the row stops offering it instead
     * of letting the user tap into the same error. Not persisted: a new session gets
     * a fresh attempt, because the cause may have been transient (a codec busy with
     * another app, storage briefly unmounted).
     */
    private val unplayablePaths = mutableSetOf<String>()

    private val conn = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            speechService = (binder as SpeechService.LocalBinder).getService()
            bound = true
            speechService?.addClient(uiClient)
            adoptStoredOutcome()
            render()
        }

        override fun onServiceDisconnected(name: ComponentName) {
            speechService?.removeClient(uiClient)
            speechService = null
            bound = false
            // Nothing is in flight that this screen can observe any more. A stale
            // "preparing" would otherwise outlive the service it described.
            readPreparing = false
            render()
        }
    }

    /**
     * The screen's interest in playback lifecycle.
     *
     * A client object rather than the single callback slots the service used to
     * expose: the floating player is bound at the same time, and shared slots meant
     * whichever bound last took the events from the other.
     */
    private val uiClient = object : SpeechService.Client {
        override fun onStart() {
            // Audio has started, so the synthesis wait is over.
            readPreparing = false
            render()
            startTicker()
        }

        override fun onPreviewStart(voiceId: String) {
            val voice = BackendConfig.VOICES.firstOrNull { it.id == voiceId }
            binding.tvState.text = getString(R.string.preview_playing)
            binding.tvSubstate.text = voice?.name.orEmpty()
        }
        override fun onPause() {
            // The moment that matters: leaving the app. Recorded here so a return
            // carries on even if the process is killed while backgrounded.
            rememberProgress()
            render()
        }
        override fun onResume() { render(); startTicker() }

        override fun onComplete() {
            stopTicker()
            // The engine has no completion state, and the service stops itself next,
            // so the fact is recorded here or it is lost.
            readPreparing = false
            readCompleted = true
            readFailure = null
            render()
        }

        override fun onError(msg: String) {
            readPreparing = false
            // A fallback failure is not a terminal one: the read continues on the
            // offline voice, and [PlaybackPhasePolicy] keeps a live read live. The
            // message still reaches the user as a notice.
            readFailure = msg
            readCompleted = false
            showNotice(msg)
            render()
        }

        /**
         * The auditioning sample ended; [message] is why it failed, or null.
         *
         * The sample is not the passage. Painting the read's terminal phases from it
         * would claim "the read stopped" for a passage the user merely interrupted to
         * hear a voice, so the reason is shown as a notice and the read's own state is
         * repainted from its own facts.
         */
        override fun onPreviewEnd(message: String?) {
            if (message != null) showNotice(message)
            render()
            if (PlaybackPhasePolicy.keepsTicking(surfacePhase())) startTicker()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupVoice()
        binding.btnPreviewVoice.setOnClickListener { previewVoice() }
        setupSpeed()
        setupPitch()
        setupActions()
        setupPassageField()
        refreshStorageLabel()
        requestNotificationPermissionIfNeeded()
        restoreLastPassage()
        consumeIncomingText(intent)
        refreshLibrary()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeIncomingText(intent)
    }

    /**
     * Text handed over by another app — a PROCESS_TEXT selection or a plain share.
     * Both are accepted so the read starts from whichever route the user took.
     *
     * The read starts immediately. Selecting text and choosing Sonata is an explicit
     * request to hear it; making the user then tap Read would contradict the whole
     * point of the handoff. (A relaunch with the restored passage deliberately does
     * *not* auto-read: coming back to the app is not a request to listen.)
     */
    private fun consumeIncomingText(intent: Intent?) {
        val incoming = intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)
            ?: intent?.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT_READONLY)
            ?: intent?.getCharSequenceExtra(Intent.EXTRA_TEXT)
            ?: return
        val text = incoming.toString().trim()
        if (text.isEmpty()) return

        binding.etText.setText(text)
        renderWordCount()
        read()
    }

    /**
     * Restore the passage the user was last reading.
     *
     * A read-aloud app is used in bursts — the user leaves to do something else and
     * comes back. Losing the text on every launch would make that unusable, so the
     * last passage is kept unless the user cleared it.
     */
    private fun restoreLastPassage() {
        if (binding.etText.text?.isNotBlank() == true) return
        val last = prefs.lastPassage
        if (last.isNotBlank()) binding.etText.setText(last)
        renderWordCount()
    }

    private fun rememberPassage() {
        prefs.lastPassage = binding.etText.text?.toString().orEmpty()
    }

    // ── Controls ──────────────────────────────────────────────────────────────

    private fun setupVoice() {
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            BackendConfig.VOICES.map { it.toString() },
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        binding.spinnerVoice.adapter = adapter

        // Heal a preference that names a voice this build no longer offers. It can
        // name `george`, `ryan`, or `aetheria`, which the gateway answers with 502, so
        // leaving it in place would make the app fail for a user who never touched the
        // picker. Written back once, at startup.
        val resolved = BackendConfig.resolveVoiceId(prefs.voice)
        if (resolved != prefs.voice) prefs.voice = resolved
        binding.spinnerVoice.setSelection(BackendConfig.indexOf(resolved))
        binding.spinnerVoice.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p: AdapterView<*>, v: View?, pos: Int, id: Long) {
                prefs.voice = BackendConfig.VOICES[pos].id
                renderVoiceBadge()
            }

            override fun onNothingSelected(p: AdapterView<*>) {}
        }
        renderVoiceBadge()
    }

    /** The voice is worth naming once, quietly, so the user knows what they hear. */
    private fun renderVoiceBadge() {
        val voice = BackendConfig.VOICES[BackendConfig.indexOf(prefs.voice)]
        binding.tvVoiceBadge.text = voice.name
    }

    /**
     * Audition the selected voice.
     *
     * The sample is per-voice rather than one generic sentence, because a voice is
     * chosen for how it handles a kind of prose. Reading "the quick brown fox" tells
     * the user nothing about whether a voice suits a chapter of fiction, which is
     * the actual decision. The lines below are the ones that make the differences
     * audible: sentence rhythm, questions, and a long clause.
     */
    private fun previewVoice() {
        val voice = BackendConfig.VOICES[BackendConfig.indexOf(prefs.voice)]
        clearNotice()

        // A sample supersedes whatever the engine is doing — two audio streams cannot
        // play at once, so auditioning a voice stops the read. Record where the read
        // had got to first, so "Carry on" brings the user back instead of the sample
        // silently costing them their place.
        rememberProgress()
        binding.tvState.text = getString(R.string.preview_playing)
        binding.tvSubstate.text = voice.name
        startForegroundService(
            Intent(this, SpeechService::class.java).apply {
                action = SpeechService.ACTION_PREVIEW
                putExtra(SpeechService.EXTRA_VOICE_ID, voice.id)
                putExtra(SpeechService.EXTRA_TEXT, VOICE_SAMPLES[voice.id] ?: DEFAULT_VOICE_SAMPLE)
            },
        )
    }

    private fun setupSpeed() {
        binding.seekSpeed.max = SpeedSteps.SPEEDS.size - 1
        binding.seekSpeed.progress = SpeedSteps.indexOf(prefs.speed)
        renderSpeed(prefs.speed)
        binding.seekSpeed.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val s = SpeedSteps.SPEEDS[progress]
                prefs.speed = s
                renderSpeed(s)
                // The speed is applied per synthesis request, so a change mid-read
                // takes effect from the next piece. Saying so is the difference
                // between "it works, shortly" and "the slider does nothing".
                if (speechService?.isPlaying == true || speechService?.isPaused == true) {
                    showNotice("Speed ${s}× from the next part")
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar) {}

            // The notice is transient: clear it once the user has settled on a value,
            // so it does not sit there for the rest of the read.
            override fun onStopTrackingTouch(sb: SeekBar) {
                if (speechService?.isPlaying != true && speechService?.isPaused != true) {
                    clearNotice()
                }
            }
        })

        // The chip steps the speed without opening More: the most common
        // adjustment, one tap away.
        binding.btnSpeed.setOnClickListener {
            val next = SpeedSteps.next(prefs.speed)
            prefs.speed = next
            binding.seekSpeed.progress = SpeedSteps.indexOf(next)
            renderSpeed(next)
            if (speechService?.isPlaying == true || speechService?.isPaused == true) {
                showNotice("Speed ${next}× from the next part")
            }
        }
    }

    private fun renderSpeed(speed: Float) {
        binding.btnSpeed.text = "${speed}×"
        binding.tvSpeedValue.text = when {
            speed < 0.9f -> "${speed}× — slower than normal"
            speed > 1.6f -> "${speed}× — much faster"
            speed > 1.05f -> "${speed}× — faster than normal"
            else -> "${speed}× — normal pace"
        }
    }

    private fun setupPitch() {
        binding.seekPitch.max = 20
        binding.seekPitch.progress = ((prefs.pitch - 0.5f) * 20f / 1.5f).toInt().coerceIn(0, 20)
        renderPitch(prefs.pitch)
        binding.seekPitch.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val p = 0.5f + progress * 1.5f / 20f
                prefs.pitch = p
                renderPitch(p)
            }

            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
    }

    private fun renderPitch(pitch: Float) {
        binding.tvPitchValue.text = String.format("%.2f×", pitch)
    }

    private fun setupPassageField() {
        binding.etText.addTextChangedListener(
            object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    renderWordCount()
                }
            },
        )
        renderWordCount()
    }

    /**
     * A count the user can act on. Characters matter for the read; words and the
     * approximate listening time matter for deciding whether to start it.
     */
    private fun renderWordCount() {
        val text = binding.etText.text?.toString().orEmpty().trim()
        if (text.isEmpty()) {
            binding.tvWordCount.text = ""
            binding.btnClear.visibility = View.GONE
            return
        }
        binding.btnClear.visibility = View.VISIBLE

        val words = text.split(Regex("\\s+")).count { it.isNotBlank() }
        val minutes = words / WORDS_PER_MINUTE
        val duration = when {
            minutes < 1 -> "under a minute"
            minutes == 1 -> "about a minute"
            else -> "about $minutes minutes"
        }
        binding.tvWordCount.text = "$words words · $duration"
    }

    private fun setupActions() {
        binding.btnPlay.setOnClickListener {
            if (speechService?.isPaused == true) speechService?.resume() else read()
        }
        binding.btnStop.setOnClickListener { stopRead() }
        binding.btnMore.setOnClickListener { toggleMore() }
        binding.miniStop.setOnClickListener { stopRead() }
        binding.miniPlayPause.setOnClickListener { togglePause() }
        binding.miniFloat.setOnClickListener { floatOverlay() }

        binding.btnResume.setOnClickListener { resumeRead() }
        binding.btnPaste.setOnClickListener { pasteFromClipboard() }
        binding.btnSaveNarration.setOnClickListener { saveNarration() }
        binding.btnClear.setOnClickListener {
            binding.etText.setText("")
            rememberPassage()
            clearNotice()
            render()
        }
    }

    private fun pasteFromClipboard() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = clipboard.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(this).toString()
        } else {
            ""
        }
        if (text.isBlank()) {
            showNotice(getString(R.string.clipboard_empty))
            return
        }
        binding.etText.setText(text)
        binding.etText.setSelection(binding.etText.text?.length ?: 0)
        clearNotice()
        render()
    }

    private fun toggleMore() {
        val open = binding.panelMore.visibility == View.VISIBLE
        binding.panelMore.visibility = if (open) View.GONE else View.VISIBLE
        if (!open) refreshStorageLabel()
    }

    private fun togglePause() {
        val svc = speechService ?: return
        if (svc.isPaused) svc.resume() else svc.pause()
        render()
    }

    /**
     * Where a "carry on" would resume, or 0 when there is nothing to carry on from.
     *
     * Returns 0 unless the stored passage is the one on screen, so a stale offset
     * from a different passage can never be applied. Near the end of a passage there
     * is nothing worth resuming, so the affordance disappears rather than offering
     * to read the last few characters.
     */
    private fun resumableOffset(): Int = ResumePoint.offset(
        storedPassage = prefs.lastPassage,
        storedOffset = prefs.lastSpokenChars,
        currentPassage = binding.etText.text?.toString().orEmpty(),
    )

    /** Carry on from the stored position in this passage. */
    private fun resumeRead() {
        val at = resumableOffset()
        if (at <= 0) return
        readFrom(at)
    }

    /**
     * Present the outcome of a read that ended while this screen was not bound.
     *
     * The service records how a read ended before it stops itself, so a read that
     * finished while the user was in another app comes back as Completed rather
     * than Ready — the state the screen could previously only show while it was
     * watching. [ReadOutcomePolicy] withholds the record when it describes
     * different text or would paint over a read that is running now.
     */
    private fun adoptStoredOutcome() {
        val stored = prefs.consumeOutcome() ?: return
        val outcome = ReadOutcomePolicy.adopt(
            stored = stored,
            currentPassage = binding.etText.text?.toString().orEmpty(),
            live = speechService?.isPlaying == true || speechService?.isPaused == true,
        ) ?: return
        readPreparing = false
        when (outcome.status) {
            ReadOutcome.Status.COMPLETED -> {
                readCompleted = true
                readFailure = null
            }
            ReadOutcome.Status.FAILED -> {
                readCompleted = false
                readFailure = outcome.message
            }
        }
    }

    private fun stopRead() {
        rememberProgress()
        speechService?.stop()
        stopTicker()
        // A deliberate stop is neither a finish nor a failure: the passage is
        // unfinished and the screen goes back to ready.
        readPreparing = false
        readCompleted = false
        readFailure = null
        render()
    }

    private fun read() {
        readFrom(fromChar = 0)
    }

    /**
     * Start a read, optionally from a character offset.
     *
     * [fromChar] is what the "carry on" affordance passes. The engine clamps it, so
     * a stale value cannot start a read past the end of the text.
     */
    private fun readFrom(fromChar: Int) {
        val text = binding.etText.text?.toString()
        // Dismiss the keyboard: the user has committed to listening, and a
        // keyboard covering half the screen is the wrong thing to leave behind.
        (getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)
            ?.hideSoftInputFromWindow(binding.etText.windowToken, 0)

        when (val validation = TextLimits.validate(text)) {
            is TextValidation.Empty -> showNotice(getString(R.string.empty_passage))
            is TextValidation.Truncated -> {
                showNotice("Reading the first $MAX_INPUT_CHARS characters")
                dispatch(validation.text, fromChar)
            }
            is TextValidation.Ready -> dispatch(validation.text, fromChar)
        }
    }

    private fun dispatch(text: String, fromChar: Int = 0) {
        clearNotice()
        rememberPassage()
        readingPassage = text
        // A new read supersedes any outcome still on record: presenting the previous
        // read's "Completed" over one the user just started would be a false claim.
        prefs.clearOutcome()
        // A fresh read of the same passage restarts from the top, so any stored
        // position is no longer where the user is.
        prefs.rememberProgress(text, fromChar)
        // The wait is real: the engine has to prepare the first piece, and until
        // audio starts the screen is neither playing nor paused. Recorded here so
        // render() can say so instead of showing a stale line.
        readPreparing = true
        preparingSince = SystemClock.elapsedRealtime()
        readCompleted = false
        readFailure = null
        render()
        startForegroundService(
            Intent(this, SpeechService::class.java).apply {
                action = SpeechService.ACTION_SPEAK
                putExtra(SpeechService.EXTRA_TEXT, text)
                putExtra(SpeechService.EXTRA_LABEL, "SONATA")
                putExtra(SpeechService.EXTRA_FROM_CHAR, fromChar)
            },
        )
        startTicker()
    }

    /**
     * Collapse to the floating player so the read continues over other apps.
     *
     * Requires the overlay permission; when it is absent the user is told where to
     * grant it and taken there, rather than the button silently doing nothing —
     * which is what made the founder report that the floating player "does not open
     * or float at all".
     */
    private fun floatOverlay() {
        if (!Settings.canDrawOverlays(this)) {
            showNotice(getString(R.string.overlay_permission_prompt))
            Toast.makeText(
                this,
                "Allow 'Display over other apps' to use the floating player",
                Toast.LENGTH_LONG,
            ).show()
            startActivity(
                Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")),
            )
            return
        }
        val preview = binding.etText.text?.toString().orEmpty()
        val intent = Intent(this, FloatingOverlayService::class.java).apply {
            putExtra(FloatingOverlayService.EXTRA_LABEL, "SONATA")
            putExtra(FloatingOverlayService.EXTRA_PREVIEW, preview)
        }
        // startForegroundService, not startService: the overlay is a foreground
        // service now, and Android requires the start to say so.
        //
        // Wrapped because a throw here used to take the whole app down: Android
        // throws ForegroundServiceStartNotAllowedException when the app is not
        // allowed to start a foreground service, and crashing on the button the user
        // just pressed is the worst possible answer. Saying why is a usable one.
        try {
            ContextCompat.startForegroundService(this, intent)
        } catch (e: Exception) {
            Log.w(TAG, "could not start the floating player: ${e.message}")
            showNotice(getString(R.string.overlay_failed))
            return
        }

        // Deliberately *not* moveTaskToBack. Sending the app away immediately meant
        // that if the overlay failed to attach the user was left staring at their
        // home screen with no idea why — the failure mode that produced the report
        // "the floating player does not open or float at all". Leaving Sonata in
        // front shows the player appearing over it, so the user can see that it
        // worked and then switch apps themselves.
        showNotice(getString(R.string.overlay_started))
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    override fun onStart() {
        super.onStart()
        bindService(Intent(this, SpeechService::class.java), conn, BIND_AUTO_CREATE)
    }

    override fun onResume() {
        super.onResume()
        // The overlay permission may have been granted while the app was away.
        if (overlayDeniedNoticeShown && Settings.canDrawOverlays(this)) {
            overlayDeniedNoticeShown = false
            showNotice("Floating player enabled — tap Float to use it")
        }
        // A wait that elapsed while the screen was away has no tick to be noticed
        // on, so it is settled here before the first paint.
        settlePreparation()
        render()
        // A narration saved while the screen was away (or by another path) must be
        // visible when the user comes back, not only after the next save.
        refreshLibrary()
        if (PlaybackPhasePolicy.keepsTicking(surfacePhase())) startTicker()
    }

    override fun onStop() {
        super.onStop()
        stopTicker()
        rememberPassage()
        // The client is removed below, so a start that happens while the screen is
        // away is never delivered here. Clearing the wait keeps the screen from
        // reporting a preparation that may already be over; live state is read
        // again on the next bind.
        readPreparing = false
        if (bound) {
            speechService?.removeClient(uiClient)
            runCatching { unbindService(conn) }
            bound = false
        }
    }

    private var overlayDeniedNoticeShown = false

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) return
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted) showNotice(
                "Notifications are off — playback controls will not appear in the shade",
            )
        }

    // ── Rendering ─────────────────────────────────────────────────────────────

    /**
     * Retire a wait that has gone on too long.
     *
     * A preparation is a fact the screen holds, not one the engine reports, so
     * nothing outside this class will ever correct it. Left alone it outlives the
     * service it described, and "Preparing…" becomes indistinguishable from a
     * screen that is simply stuck. Past the deadline the read is recorded as
     * failed with the reason, which is the one claim the evidence supports.
     */
    private fun settlePreparation() {
        if (!readPreparing) return
        val waited = SystemClock.elapsedRealtime() - preparingSince
        if (!PlaybackPhasePolicy.preparationExpired(waited)) return
        readPreparing = false
        readCompleted = false
        readFailure = STALLED_VOICE_MESSAGE
    }

    /** The screen's phase, from the engine's live state and the read's own facts. */
    private fun surfacePhase(): PlaybackPhase = PlaybackPhasePolicy.decide(
        PlaybackObservation(
            bound = bound,
            playing = speechService?.isPlaying == true,
            paused = speechService?.isPaused == true,
            bufferingNext = speechService?.isBufferingNext == true,
            preparing = readPreparing,
            completed = readCompleted,
            failure = readFailure,
        ),
    )

    /**
     * Repaint while the surface still has something to report.
     *
     * The continue test is the phase policy, not the engine's own
     * `isPlaying || isPaused`: during preparation the engine is neither, so that
     * test stopped the ticker on its first pass and nothing was left to notice the
     * read starting — or the wait expiring.
     */
    private fun startTicker() {
        if (tickerRunning) return
        tickerRunning = true
        ticker.post(object : Runnable {
            override fun run() {
                if (!tickerRunning) return
                settlePreparation()
                render()
                if (PlaybackPhasePolicy.keepsTicking(surfacePhase())) {
                    // Checkpoint the position at a human pace, not on every frame. A
                    // SharedPreferences write allocates and schedules a disk write,
                    // and 2.5 of those a second is pure waste — the position only
                    // needs to be durable when the user leaves or the process dies.
                    if (elapsedSinceCheckpoint() >= CHECKPOINT_MS) rememberProgress()
                    ticker.postDelayed(this, TICK_MS)
                } else {
                    tickerRunning = false
                }
            }
        })
    }

    /** Record where the read is, so a return to this passage can carry on. */
    private fun rememberProgress() {
        val svc = speechService ?: return
        // The passage actually dispatched, not the editable field: if the user edits
        // the text mid-read, the stored offset belongs to what was read, and the
        // "carry on" rule compares against the stored passage — so an edited field
        // correctly stops offering a resume rather than resuming into new text.
        prefs.rememberProgress(readingPassage, svc.spokenChars)
        lastCheckpointAt = SystemClock.elapsedRealtime()
    }

    private fun elapsedSinceCheckpoint(): Long =
        SystemClock.elapsedRealtime() - lastCheckpointAt

    private fun stopTicker() {
        tickerRunning = false
        ticker.removeCallbacksAndMessages(null)
    }

    private fun render() {
        val svc = speechService
        val playing = svc?.isPlaying == true

        val paused = svc?.isPaused == true
        val active = playing || paused

        // ── State line ────────────────────────────────────────────────────────
        // One decision, then one rendering of it. The two lines used to be decided
        // independently, so a read that had ended showed "Ready / Paste text…" —
        // the same screen as one that never started.
        val phase = surfacePhase()

        binding.tvState.text = when (phase) {
            PlaybackPhase.BUFFERING -> getString(R.string.state_buffering)
            PlaybackPhase.PLAYING -> getString(R.string.state_speaking)
            PlaybackPhase.PAUSED -> getString(R.string.state_paused)
            PlaybackPhase.COMPLETED -> getString(R.string.state_completed)
            PlaybackPhase.FAILED -> getString(R.string.state_failed)
            PlaybackPhase.PREPARING -> getString(R.string.state_preparing)
            PlaybackPhase.READY -> getString(R.string.state_ready)
            PlaybackPhase.STARTING -> getString(R.string.state_starting)
        }

        // ── Substate: what is happening, specifically ─────────────────────────
        binding.tvSubstate.text = when (phase) {
            PlaybackPhase.BUFFERING -> "Fetching the next part of the passage…"
            PlaybackPhase.PLAYING -> readProgressLabel(svc)
            PlaybackPhase.PAUSED -> "Tap play to carry on from here"
            PlaybackPhase.COMPLETED -> getString(R.string.substate_completed)
            PlaybackPhase.FAILED -> readFailure.orEmpty()
            PlaybackPhase.PREPARING -> "Starting the voice…"
            PlaybackPhase.READY -> getString(R.string.substate_ready)
            PlaybackPhase.STARTING -> "Connecting to the player…"
        }

        // ── Progress ──────────────────────────────────────────────────────────
        val total = svc?.totalChars ?: 0
        val spoken = svc?.spokenChars ?: 0
        val showProgress = active && total > 0
        binding.progressRead.visibility = if (showProgress) View.VISIBLE else View.GONE
        if (showProgress) {
            binding.progressRead.progress = ((spoken.toFloat() / total) * PROGRESS_MAX).toInt()
                .coerceIn(0, PROGRESS_MAX)
        }

        // ── Carry on ──────────────────────────────────────────────────────────
        // Only offered when a stored position belongs to *this* text and there is
        // more of it left. A button that cannot do anything must not be shown, and
        // the offset must never be applied to different text.
        val resumeAt = resumableOffset()
        binding.btnResume.visibility = if (resumeAt > 0) View.VISIBLE else View.GONE
        if (resumeAt > 0) {
            binding.btnResume.text = getString(
                R.string.action_carry_on_from,
                percent(resumeAt, binding.etText.text?.length ?: 0),
            )
        }

        // ── Primary control ───────────────────────────────────────────────────
        binding.btnPlay.text = when {
            paused -> getString(R.string.action_resume)
            playing -> getString(R.string.action_read_again)
            else -> getString(R.string.action_read)
        }
        binding.btnStop.isEnabled = active

        // ── Mini-player ───────────────────────────────────────────────────────
        binding.miniPlayer.visibility = if (active) View.VISIBLE else View.GONE
        if (active) {
            binding.miniPlayPause.setIconResource(
                if (playing) R.drawable.ic_pause else R.drawable.ic_play,
            )
            binding.miniTitle.text = readProgressLabel(svc)
            binding.miniProgress.progress = if (total > 0) {
                ((spoken.toFloat() / total) * PROGRESS_MAX).toInt().coerceIn(0, PROGRESS_MAX)
            } else {
                0
            }
            reserveSpaceForMiniPlayer()
        } else {
            clearSpaceForMiniPlayer()
        }

        // ── Backend label, when More is open ──────────────────────────────────
        // The tier the engine will actually use, not the stored preference. A label
        // that names the neural voice while the app can only reach the device's own
        // engine is the same untruth as the failed request behind it.
        binding.tvBackend.text = when (
            SynthesisTierPolicy.choose(
                preferOnline = prefs.preferEdgeTts,
                backendUrl = prefs.backendUrl,
                networkReachable = prefs.networkReachable,
            )
        ) {
            TtsEngineKind.ONLINE -> "Voice: Arkadia neural (${prefs.backendUrl})"
            TtsEngineKind.OFFLINE -> "Voice: this device's speech engine"
        }
    }

    /** A concrete position, in the terms the user is reading in. */
    private fun readProgressLabel(svc: SpeechService?): String {
        val total = svc?.totalChars ?: 0
        val spoken = svc?.spokenChars ?: 0
        val segment = svc?.segmentIndex ?: 0
        val segments = svc?.segmentCount ?: 0
        return when {
            total <= 0 -> getString(R.string.state_speaking)
            segments > 1 -> "Part $segment of $segments · ${percent(spoken, total)}%"
            else -> "${percent(spoken, total)}% of the passage"
        }
    }

    /**
     * Keep the bottom of the passage clear of the mini-player.
     *
     * The mini-player floats over the scroll view, so without this it covers the
     * hint text and the tail of the passage — the part the user is most likely to
     * be reading when they started the read. The padding is measured from the
     * mini-player's own height, so it stays correct at any font scale.
     */
    private fun reserveSpaceForMiniPlayer() {
        binding.miniPlayer.post {
            val content = binding.scrollContent
            val needed = binding.miniPlayer.height +
                resources.getDimensionPixelSize(R.dimen.space_md) * 2 +
                resources.getDimensionPixelSize(R.dimen.space_xl)
            if (content.paddingBottom != needed) {
                content.setPadding(
                    content.paddingLeft, content.paddingTop,
                    content.paddingRight, needed,
                )
            }
        }
    }

    /** Put the bottom padding back when the mini-player goes away, so a finished
     *  read does not leave a large blank gap under the passage. */
    private fun clearSpaceForMiniPlayer() {
        val content = binding.scrollContent
        val base = resources.getDimensionPixelSize(R.dimen.space_xl)
        if (content.paddingBottom != base) {
            content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, base)
        }
    }

    private fun percent(spoken: Int, total: Int): Int =
        if (total <= 0) 0 else ((spoken.toFloat() / total) * 100).toInt().coerceIn(0, 100)

    private fun showNotice(msg: String) {
        binding.tvNotice.visibility = View.VISIBLE
        binding.tvNotice.text = msg
        if (msg.contains("Display over other apps", ignoreCase = true)) {
            overlayDeniedNoticeShown = true
        }
    }

    private fun clearNotice() {
        binding.tvNotice.visibility = View.GONE
        binding.tvNotice.text = ""
    }

    private fun refreshStorageLabel() {
        val bytes = cacheDir.walkTopDown()
            .filter { it.isFile && it.name.startsWith("sonata_") }
            .sumOf { it.length() }
        binding.tvCache.text = if (bytes == 0L) {
            "No audio stored"
        } else {
            "Clear ${bytes / 1024} KB of stored audio"
        }
        binding.tvCache.setOnClickListener {
            cacheDir.walkTopDown().filter { it.isFile && it.name.startsWith("sonata_") }
                .forEach { it.delete() }
            refreshStorageLabel()
        }
    }

    /**
     * Save the current passage as a narration.
     *
     * This is the one place the screen reaches the offline engine. The work runs
     * off the main thread, and the line the user reads comes from
     * [NarrationPresenter] rather than being assembled here, so the "saved" claim
     * is the same predicate the library uses before it offers audio for playback.
     */
    private fun saveNarration() {
        if (savingNarration) return
        val text = when (val validated = TextLimits.validate(binding.etText.text)) {
            TextValidation.Empty -> {
                showNotice(getString(R.string.empty_passage))
                return
            }

            is TextValidation.Ready -> validated.text
            is TextValidation.Truncated -> validated.text
        }

        val title = DocumentTitle.fromText(text)
        savingNarration = true
        binding.btnSaveNarration.isEnabled = false
        binding.tvSaveNarrationState.text = getString(R.string.save_narration_working)

        saveScope.launch {
            val outcome = try {
                val wired = narrationEngine ?: withContext(Dispatchers.IO) {
                    EngineFactory.create(applicationContext)
                }.also { narrationEngine = it }
                withContext(Dispatchers.IO) {
                    wired.engine.narrate(text = text, title = title)
                }
            } catch (e: Exception) {
                NarrationOutcome.Failure("Saving failed: ${e.javaClass.simpleName}")
            }

            val report = NarrationPresenter.report(outcome, title)
            binding.tvSaveNarrationState.text = report.message
            binding.btnSaveNarration.isEnabled = true
            savingNarration = false
            showNotice(report.message)
            // The point of saving is having it. Without this the row the user just
            // created is invisible until the next screen resume.
            if (report.saved) refreshLibrary()
        }
    }

    /**
     * Render the saved narrations.
     *
     * The rows come from [LibraryPresenter], so the screen does not decide what is
     * playable — it draws what the presenter says is. That keeps the one rule that
     * matters ("offer audio only when the file is there") in a function with tests,
     * rather than in a view callback no test can reach.
     */
    private fun refreshLibrary() {
        libraryScope.launch {
            val store = libraryStore ?: withContext(Dispatchers.IO) {
                EngineFactory.store(applicationContext)
            }.also { libraryStore = it }

            val narrations = try {
                withContext(Dispatchers.IO) { store.allNarrations() }
            } catch (e: Exception) {
                // A library that cannot be read is empty, not a crash: the screen is
                // still usable for reading and saving.
                Log.w(TAG, "library read failed: ${e.javaClass.simpleName}")
                emptyList()
            }
            renderLibrary(narrations)
        }
    }

    private fun renderLibrary(narrations: List<Narration>) {
        val rows = LibraryPresenter.rows(narrations) { path -> isPlayableFile(path) }
        val byId = narrations.associateBy { it.id }

        binding.libraryList.removeAllViews()
        binding.tvLibrarySummary.text = LibraryPresenter.summary(rows)

        rows.forEach { row ->
            val view = layoutInflater.inflate(R.layout.item_library_row, binding.libraryList, false)
            view.findViewById<TextView>(R.id.tvRowTitle).text = row.title
            view.findViewById<TextView>(R.id.tvRowSubtitle).text = row.subtitle

            val play = view.findViewById<com.google.android.material.button.MaterialButton>(R.id.btnRowPlay)
            val path = byId[row.id]?.audioPath
            if (row.offer == LibraryOffer.REPLAY && path != null) {
                play.setOnClickListener { replay(path) }
            } else {
                play.visibility = View.GONE
            }
            binding.libraryList.addView(view)
        }
    }

    /** A row is offered only when the file is there *and* has not just failed. */
    private fun isPlayableFile(path: String): Boolean =
        path !in unplayablePaths && File(path).exists()

    /**
     * Play a saved narration from disk.
     *
     * The passage read is stopped first: two players on one speaker is the overlap
     * the playback contract forbids, and the user has just asked for this one.
     */
    private fun replay(path: String) {
        stopRead()
        libraryPlayer.stop()
        val started = libraryPlayer.play(
            File(path),
            // Re-reading on completion keeps the summary honest and releases nothing
            // the screen still needs: the player is stopped on the next play or in
            // onDestroy.
            onCompletion = { refreshLibrary() },
            onError = { showNotice(getString(R.string.library_play_failed)) },
        )
        if (started) {
            showNotice(getString(R.string.library_playing))
        } else {
            showNotice(getString(R.string.library_play_failed))
            // The file the row pointed at could not be decoded. Re-render so the row
            // stops offering it rather than failing again on the next tap.
            unplayablePaths += path
            refreshLibrary()
        }
    }

    override fun onDestroy() {
        saveScope.cancel()
        libraryScope.cancel()
        libraryPlayer.stop()
        narrationEngine?.shutdown()
        narrationEngine = null
        super.onDestroy()
    }

    private companion object {
        const val TAG = "SonataMain"

        /**
         * What the screen says when a dispatched read never produced a sample.
         *
         * Rendered as the FAILED substate, which is the phase the deadline puts the
         * read in. It is a claim about what the screen saw, not a diagnosis: the
         * engine may be slow, unavailable, or gone.
         */
        const val STALLED_VOICE_MESSAGE = "The voice did not start — tap Read aloud to try again"

        /** Used only for the "about N minutes" estimate on the count line. */
        const val WORDS_PER_MINUTE = 150

        const val PROGRESS_MAX = 1000
        /**
         * A sample per voice.
         *
         * Three sentences rather than one: a voice can sound good on a short line and
         * wear out over a paragraph, and the differences between these voices show up
         * in rhythm and in how they land a question.
         */
        private val VOICE_SAMPLES = mapOf(
            "aria" to "Hello, I am Aria. Here is how I read a long sentence, the kind that carries an idea all the way to its end. Shall I begin?",
            "jenny" to "Hello, I am Jenny. Here is how I read a long sentence, the kind that carries an idea all the way to its end. Shall I begin?",
            "sonia" to "Hello, I am Sonia. Here is how I read a long sentence, the kind that carries an idea all the way to its end. Shall I begin?",
            "christopher" to "Hello, I am Christopher. Here is how I read a long sentence, the kind that carries an idea all the way to its end. Shall I begin?",
        )

        private const val DEFAULT_VOICE_SAMPLE =
            "Hello, this is a sample of the selected voice. Shall I begin?"

        const val TICK_MS = 400L

        /**
         * How often the reading position is written down during playback. Coarse on
         * purpose: the value is only needed when the user leaves.
         */
        const val CHECKPOINT_MS = 5_000L
    }
}
