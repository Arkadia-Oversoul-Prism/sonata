package com.arkadia.sonata

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Binder
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
// MediaSessionCompat / PlaybackStateCompat live in android.support.v4.media.session
// inside androidx.media:media:1.7.0 — there is no androidx.media.session package.
import android.support.v4.media.session.MediaSessionCompat
import java.util.concurrent.CopyOnWriteArrayList
import android.support.v4.media.session.PlaybackStateCompat

/**
 * Foreground service that owns a [TtsEngine] instance.
 * Activities and the overlay bind to it via [LocalBinder].
 *
 * Commands (via startForegroundService + intent action):
 *   ACTION_SPEAK  — extras: EXTRA_TEXT, EXTRA_LABEL, EXTRA_FROM_CHAR
 *   ACTION_PAUSE
 *   ACTION_RESUME
 *   ACTION_STOP
 *
 * A SPEAK carrying no speakable text is refused (see [SpeechCommand.from]) rather
 * than promoting a foreground notification for work that will not happen.
 */
class SpeechService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): SpeechService = this@SpeechService
    }

    private val binder = LocalBinder()
    private lateinit var tts: TtsEngine
    private lateinit var prefs: Prefs
    private lateinit var mediaSession: MediaSessionCompat

    /**
     * Refreshes the notification while a read is playing.
     *
     * The notification used to be rebuilt only on start/pause/resume/complete, so
     * its progress line was computed once and then frozen — a listener opening the
     * shade mid-read saw the position from the moment the read began. This ticker
     * is what keeps it truthful.
     *
     * 2 s rather than the UI's 400 ms: the shade is read at a glance, a
     * notification update is a cross-process binder call, and a percentage that
     * moves every two seconds is already more responsive than the eye needs.
     */
    private val notifTicker = android.os.Handler(android.os.Looper.getMainLooper())
    private var notifTickerRunning = false

    private var currentText  = ""
    private var currentLabel = "SONATA"

    /** The engine that produced the current utterance, for the notification. */
    private var currentEngine: TtsEngineKind? = null

    /**
     * What this service's current utterance is.
     *
     * Distinguishes "this event ended a read" from "this event belongs to
     * something else" — a voice preview reports through the same listener, and
     * recording one of those as the passage's outcome would tell the user a read
     * they never started had failed.
     *
     * A boolean was not enough to answer that. A sample supersedes the read, so
     * "a read is in progress" stayed true while the sample ran, and the sample's
     * failure was recorded against the passage. [UtteranceAttributionPolicy] now
     * decides from what is actually in flight.
     */
    private var inFlight: InFlightUtterance = InFlightUtterance.NONE

    // ── Lifecycle callbacks exposed to bound clients ────────────────────────
    //
    // A list, not single slots. The main screen and the floating player are both
    // bound at once, and with one mutable slot per callback whichever client bound
    // last silently took the callback away from the other. The visible symptom was
    // a floating player that never dismissed itself when the read finished, and a
    // main screen whose state went stale while the overlay was up.
    private val clients = CopyOnWriteArrayList<Client>()

    /** A bound client's interest in playback lifecycle events. */
    interface Client {
        fun onStart() {}
        fun onPause() {}
        fun onResume() {}
        fun onComplete() {}
        fun onError(msg: String) {}
        /** A voice sample started, so the screen can show it is auditioning. */
        fun onPreviewStart(voiceId: String) {}

        /**
         * The auditioning sample ended; [message] is why it failed, or null if it
         * finished. Separate from [onComplete] and [onError] because a sample
         * supersedes the read: its end is not the passage's end.
         */
        fun onPreviewEnd(message: String? = null) {}
    }

    fun addClient(client: Client) {
        if (!clients.contains(client)) clients += client
    }

    fun removeClient(client: Client) {
        clients -= client
    }

    /**
     * Deliver a terminal event to the line it belongs to.
     *
     * [surface] is decided by the caller *before* [inFlight] is cleared: clearing it
     * first would make every event look unattributable, and a sample's end would be
     * delivered as the passage's.
     */
    private fun notifyTerminal(surface: LiveSurface, message: String?) {
        clients.forEach {
            when {
                surface == LiveSurface.PREVIEW -> it.onPreviewEnd(message)
                message == null -> it.onComplete()
                else -> it.onError(message)
            }
        }
    }

    /** User-presentable message for the most recent failure, if any. */
    var lastError: String? = null
        private set

    /** Set when the current utterance is offline speech after an online failure. */
    var fellBackOffline: Boolean = false
        private set

    /** The voice being auditioned, while a preview is in flight. */
    private var previewVoiceId: String? = null

    // ── Service lifecycle ──────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        tts = TtsEngine(
            settings  = prefs,
            cacheDir  = cacheDir,
            transport = OkHttpTtsTransport(),
            player    = AndroidAudioPlayer(),
            offline   = AndroidOfflineVoice(this),
        )
        setupMediaSession()
        tts.listener = ttsListener
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (val command = SpeechCommand.from(intent)) {
            is SpeechCommand.Speak -> {
                currentText   = command.text
                currentLabel  = command.label
                lastError     = null
                fellBackOffline = false
                inFlight = InFlightUtterance.READ
                promoteToForeground(playing = true)
                tts.speakFrom(command.text, command.fromChar)
            }

            // A voice sample. It must not touch currentText or the reading position,
            // and it must not claim the foreground: a one-second sample that leaves a
            // notification and a foreground service behind is worse than the sample
            // is good. It runs in the service so it reuses the engine, transport and
            // player, then stops itself when the utterance completes.
            is SpeechCommand.Preview -> {
                // The sample supersedes any read, so this service is no longer reading
                // a passage. Saying so is what keeps the sample's terminal event from
                // being recorded as the passage's outcome.
                inFlight = InFlightUtterance.PREVIEW
                previewVoiceId = command.voiceId
                lastError = null
                clients.forEach { it.onPreviewStart(command.voiceId) }
                tts.preview(command.text, command.voiceId)
            }

            SpeechCommand.Pause  -> { tts.pause();  updateNotification(playing = false) }
            SpeechCommand.Resume -> { tts.resume(); updateNotification(playing = true)  }
            SpeechCommand.Stop   -> stopReading()

            // No action, or a SPEAK with no speakable text: do not claim
            // foreground for work that will not happen.
            SpeechCommand.None -> {
                if (intent?.action == ACTION_SPEAK) {
                    // A read was asked for and there is nothing speakable to read, so
                    // this is the read's failure whatever was in flight before it.
                    inFlight = InFlightUtterance.READ
                    lastError = "Nothing to read"
                    notifyTerminal(UtteranceAttributionPolicy.liveSurface(inFlight), lastError!!)
                }
                stopSelf(startId)
            }
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        stopNotifTicker()
        tts.shutdown()
        mediaSession.release()
        super.onDestroy()
    }

    /**
     * Start refreshing the notification while something is playing.
     *
     * Idempotent: every start path calls it, and a second call while the ticker
     * is already running must not start a second one.
     */
    private fun startNotifTicker() {
        if (notifTickerRunning) return
        notifTickerRunning = true
        notifTicker.post(object : Runnable {
            override fun run() {
                if (!notifTickerRunning) return
                // Only while genuinely playing: a paused read has a fixed
                // position, and rewriting the same notification every two
                // seconds would be pure waste.
                if (tts.isPlaying) {
                    updateNotification(playing = true)
                    notifTicker.postDelayed(this, NOTIF_TICK_MS)
                } else {
                    notifTickerRunning = false
                }
            }
        })
    }

    private fun stopNotifTicker() {
        notifTickerRunning = false
        notifTicker.removeCallbacksAndMessages(null)
    }

    // ── Public control surface (used when bound) ───────────────────────────

    /**
     * Persist a new speed. The engine reads speed per request, so this applies
     * from the next read rather than mid-utterance — the UI says so rather than
     * implying an immediate change.
     */
    fun applySpeed(speed: Float) {
        prefs.speed = speed
    }

    fun pause()  { tts.pause();  updateNotification(playing = false) }
    fun resume() { tts.resume(); updateNotification(playing = true)  }
    fun stop()   = stopReading()

    /**
     * Stop the read, whoever asked.
     *
     * The notification's Stop action arrives as an intent and the bound screens call
     * [stop]; both are the same user request, so they must be the same operation.
     * They were not: the intent path only called `stopSelf()`, leaving the engine
     * playing and the foreground notification posted until `onDestroy` ran
     * asynchronously. In that window `isPlaying` was still true, so a bound screen
     * kept painting "Playing" after the user had pressed Stop.
     */
    private fun stopReading() {
        inFlight = InFlightUtterance.NONE
        tts.stop()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    val isPlaying get() = tts.isPlaying
    val isPaused  get() = tts.isPaused

    /** True while the read has run past a piece and is fetching the next one. */
    val isBufferingNext: Boolean get() = tts.isBufferingNext

    /** Characters of the passage spoken so far, for a real progress read. */
    val spokenChars: Int get() = tts.spokenChars

    /** Characters in the passage being read. */
    val totalChars: Int get() = tts.totalChars

    /** How many pieces the current read is split into; 0 when offline or idle. */
    val segmentCount: Int get() = tts.segmentCount

    /** 1-based index of the piece playing; 0 when nothing is segmented. */
    val segmentIndex: Int get() = tts.segmentIndex

    /** Which tier is speaking; null when idle. */
    val engineInUse: TtsEngineKind? get() = tts.currentEngine

    // ── TTS listener ───────────────────────────────────────────────────────

    private val ttsListener = object : TtsEngine.Listener {
        override fun onStart(engine: TtsEngineKind) {
            currentEngine = engine
            fellBackOffline = engine == TtsEngineKind.OFFLINE
            updateNotification(playing = true)
            startNotifTicker()
            clients.forEach { it.onStart() }
        }

        override fun onPaused(engine: TtsEngineKind) {
            currentEngine = engine
            stopNotifTicker()
            updateNotification(playing = false)
            clients.forEach { it.onPause() }
        }

        override fun onResumed(engine: TtsEngineKind) {
            currentEngine = engine
            updateNotification(playing = true)
            startNotifTicker()
            clients.forEach { it.onResume() }
        }

        override fun onComplete() {
            currentEngine = null
            lastError = null
            stopNotifTicker()
            // Decided before `inFlight` is cleared: an event whose in-flight fact has
            // already been erased is unattributable, and a sample's end would reach
            // the read's line.
            val surface = UtteranceAttributionPolicy.liveSurface(inFlight)

            // A finished preview is not a finished read. Reporting it as one would
            // tell the main screen the passage had been read, which it has not, and
            // the sample is not the passage. The sample's own line is still told it
            // ended, or the screen keeps claiming it is auditioning for ever.
            if (inFlight == InFlightUtterance.PREVIEW) {
                previewVoiceId = null
                inFlight = InFlightUtterance.NONE
                notifyTerminal(surface, message = null)
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return
            }

            stopForeground(STOP_FOREGROUND_REMOVE)
            // Recorded before stopSelf(): this instance is about to die, and a
            // screen that was not bound at this moment would otherwise come back
            // to "Ready" for a read that reached the end.
            if (UtteranceAttributionPolicy.onComplete(inFlight) == TerminalRecord.COMPLETION) {
                prefs.rememberOutcome(currentText, ReadOutcome.Status.COMPLETED, null)
                // The passage was read to the end, so there is nothing left to carry
                // on to. Without this the last mid-read checkpoint — up to
                // CHECKPOINT_MS stale — survives completion, and the screen offers to
                // resume a passage that is already finished.
                prefs.rememberProgress(currentText, 0)
            }
            inFlight = InFlightUtterance.NONE
            // Notified before stopSelf(): the service is gone by the time the last
            // client runs, and a client that only learns of completion from a
            // destroyed service can never dismiss itself.
            notifyTerminal(surface, message = null)
            stopSelf()
        }

        override fun onError(msg: String, fellBackTo: TtsEngineKind?) {
            // Surface the failure instead of swallowing it and dying silently.
            lastError = msg
            stopNotifTicker()
            fellBackTo?.let {
                currentEngine = it
                fellBackOffline = true
            }
            // Decided before `inFlight` is cleared, for the same reason as onComplete:
            // a sample's failure must reach the sample's line, not the read's.
            val surface = UtteranceAttributionPolicy.liveSurface(inFlight)
            notifyTerminal(surface, msg)
            if (fellBackTo == null) {
                // A terminal failure of a read. Recorded for the same reason as a
                // completion: the screen may not be bound, and the service is about
                // to stop. A sample's failure is not a read's — the read a sample
                // superseded was interrupted by the user, not failed — so
                // [UtteranceAttributionPolicy] decides from what is in flight.
                if (UtteranceAttributionPolicy.onTerminalError(inFlight) == TerminalRecord.FAILURE) {
                    prefs.rememberOutcome(currentText, ReadOutcome.Status.FAILED, msg)
                }
                inFlight = InFlightUtterance.NONE
                currentEngine = null
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    // ── Notification ───────────────────────────────────────────────────────

    private fun promoteToForeground(playing: Boolean) {
        val notification = buildNotification(playing)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                SonataApp.NOTIF_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(SonataApp.NOTIF_ID, notification)
        }
    }

    private fun buildNotification(playing: Boolean): Notification {
        val pauseResumeAction = if (playing) ACTION_PAUSE else ACTION_RESUME
        val pauseResumeLabel  = if (playing) "Pause"     else "Resume"
        val pauseResumeIcon   = if (playing)
            android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play

        val pauseResumeIntent = PendingIntent.getService(
            this, 0,
            Intent(this, SpeechService::class.java).apply { action = pauseResumeAction },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this, 1,
            Intent(this, SpeechService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openIntent = PendingIntent.getActivity(
            this, 2,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setState(
                    if (playing) PlaybackStateCompat.STATE_PLAYING
                    else         PlaybackStateCompat.STATE_PAUSED,
                    PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1f
                )
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_STOP
                )
                .build()
        )

        val preview = NotificationText.preview(currentText)
        val engineNote = NotificationText.voice(currentEngine, fellBackOffline)
        // The position is worth showing: a long read is the normal case now, and
        // "how far in am I?" is the question the shade is opened to answer.
        val positionNote = NotificationText.position(
            spokenChars = tts.spokenChars,
            totalChars = tts.totalChars,
            segmentIndex = tts.segmentIndex,
            segmentCount = tts.segmentCount,
            buffering = tts.isBufferingNext,
            playing = playing,
        )
        val body = listOfNotNull(preview, positionNote, engineNote)
            .joinToString(" · ")

        return NotificationCompat.Builder(this, SonataApp.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_sonata)
            .setContentTitle(currentLabel)
            .setContentText(body)
            .setContentIntent(openIntent)
            .addAction(pauseResumeIcon, pauseResumeLabel, pauseResumeIntent)
            .addAction(android.R.drawable.ic_delete, "Stop", stopIntent)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1)
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(playing)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    private fun updateNotification(playing: Boolean) {
        getSystemService(android.app.NotificationManager::class.java)
            .notify(SonataApp.NOTIF_ID, buildNotification(playing))
    }

    private fun setupMediaSession() {
        mediaSession = MediaSessionCompat(this, "SonataSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay()  { resume() }
                override fun onPause() { pause()  }
                override fun onStop()  { stop()   }
            })
            isActive = true
        }
    }

    companion object {
        const val ACTION_SPEAK  = "com.arkadia.sonata.SPEAK"
        /** Speak a short sample of one voice and stop. Never a read. */
        const val ACTION_PREVIEW = "com.arkadia.sonata.PREVIEW"
        const val EXTRA_VOICE_ID = "voiceId"
        const val ACTION_PAUSE  = "com.arkadia.sonata.PAUSE"
        const val ACTION_RESUME = "com.arkadia.sonata.RESUME"
        const val ACTION_STOP   = "com.arkadia.sonata.STOP"
        const val EXTRA_TEXT    = "text"
        const val EXTRA_LABEL   = "label"
        /** Character offset to begin reading from; 0 (the default) reads it all. */
        const val EXTRA_FROM_CHAR = "fromChar"

        /** How often the notification's progress line is refreshed while playing. */
        const val NOTIF_TICK_MS = 2_000L
    }
}
