package com.aiyifan.app.feature.video

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.ResultReceiver
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.aiyifan.app.R
import com.aiyifan.app.core.data.AppGraph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

@OptIn(UnstableApi::class)
class ListenVideoService : MediaSessionService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var controller: VideoPlaybackController? = null
    private var listeningId: String? = null
    private var reopenPage: PendingIntent? = null
    private var removeStateListener: (() -> Unit)? = null
    private var removePositionListener: (() -> Unit)? = null
    private var advanceJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        setListener(object : Listener {
            override fun onForegroundServiceStartNotAllowedException() {
                val id = listeningId ?: return
                Toast.makeText(this@ListenVideoService, R.string.listen_video_start_failed, Toast.LENGTH_SHORT).show()
                controller?.endListening(id)
            }
        })
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? =
        controller?.takeIf { it.isListening && it.listeningId == listeningId }?.mediaSession

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            if (controller == null) stopSelf(startId) else super.onStartCommand(intent, flags, startId)
            return START_NOT_STICKY
        }
        val receiver = IntentCompat.getParcelableExtra(intent, EXTRA_RESULT, ResultReceiver::class.java)
        val id = intent.getStringExtra(ListenVideoActivity.EXTRA_LISTENING_ID)
        val playback = AppGraph.videoPlaybackController
        val session = playback.mediaSession
        if (controller != null || id == null || session == null ||
            !playback.beginListening(id, intent.getLongExtra(EXTRA_SELECTION, -1L))
        ) {
            receiver?.send(RESULT_FAILED, null)
            if (controller == null) stopSelf(startId)
            return START_NOT_STICKY
        }

        controller = playback
        listeningId = id
        val page = ListenVideoActivity.intent(this, id)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val pendingPage = PendingIntent.getActivity(this, 0, page,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT)
        reopenPage = pendingPage
        session.setSessionActivity(pendingPage)
        addSession(session)
        removePositionListener = playback.addPositionListener { advance(playback, it) }
        removeStateListener = playback.addStateListener {
            if (!playback.isListening || playback.listeningId != id) {
                clearSession(playback)
                stopSelf()
            } else if (playback.isPlaybackEnded) {
                advance(playback)
            }
        }
        receiver?.send(RESULT_STARTED, null)
        if (playback.isPlaybackEnded) advance(playback)
        return START_NOT_STICKY
    }

    private fun advance(playback: VideoPlaybackController, positionMs: Long? = null) {
        if (advanceJob?.isActive == true || playback.isLoading || !playback.isListening) return
        val job = scope.launch(start = CoroutineStart.LAZY) {
            playback.advanceAutomatically(positionMs)
        }
        advanceJob = job
        job.start()
    }

    private fun clearSession(playback: VideoPlaybackController) {
        advanceJob?.cancel()
        removePositionListener?.invoke()
        removePositionListener = null
        removeStateListener?.invoke()
        removeStateListener = null
        playback.mediaSession?.let(::removeSession)
        reopenPage?.cancel()
        reopenPage = null
        controller = null
        listeningId = null
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
    }

    override fun onDestroy() {
        controller?.let { playback ->
            val ownsPlayback = playback.isListening && playback.listeningId == listeningId
            clearSession(playback)
            if (ownsPlayback) playback.release()
        }
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_START = "com.aiyifan.app.action.START_LISTEN_VIDEO"
        private const val EXTRA_SELECTION = "selection"
        private const val EXTRA_RESULT = "result"
        private const val RESULT_FAILED = 0
        internal const val RESULT_STARTED = 1

        internal fun startIntent(context: Context, id: String, selection: Long, result: ResultReceiver) =
            Intent(context, ListenVideoService::class.java)
                .setAction(ACTION_START)
                .putExtra(ListenVideoActivity.EXTRA_LISTENING_ID, id)
                .putExtra(EXTRA_SELECTION, selection)
                .putExtra(EXTRA_RESULT, result)
    }
}
