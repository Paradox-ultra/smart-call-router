package com.paradox.smartcallrouter.service.notification

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.paradox.smartcallrouter.R
import com.paradox.smartcallrouter.domain.model.CallPhase
import com.paradox.smartcallrouter.domain.model.DeviceRole
import com.paradox.smartcallrouter.domain.model.EndpointType
import com.paradox.smartcallrouter.domain.model.LiveCallState
import com.paradox.smartcallrouter.domain.model.RouteEndpoint
import com.paradox.smartcallrouter.domain.model.RoutingSettings
import com.paradox.smartcallrouter.domain.model.SwitchStatus
import com.paradox.smartcallrouter.graph
import com.paradox.smartcallrouter.presentation.MainActivity

/**
 * A quiet, low-priority status notification during calls. It never shows the caller's number or name,
 * and it never answers calls: answering stays with the phone's own call screen and the watch.
 */
class CallNotifier(private val context: Context) {
    companion object {
        const val CHANNEL = "call_routing"
        const val ID_STATUS = 41
        const val ID_SUGGEST = 42
        const val ACTION_ROUTE = "com.paradox.smartcallrouter.ROUTE"
        const val EXTRA_TYPE = "type"
        const val EXTRA_ADDRESS = "address"
    }

    private val nm = NotificationManagerCompat.from(context)

    init {
        val ch = NotificationChannel(CHANNEL, context.getString(R.string.channel_call_routing), NotificationManager.IMPORTANCE_LOW).apply {
            description = context.getString(R.string.channel_call_routing_desc)
            setShowBadge(false)
        }
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    private fun allowed() = ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun routeAction(e: RouteEndpoint, req: Int): PendingIntent = PendingIntent.getBroadcast(
        context, req,
        Intent(context, RouteActionReceiver::class.java).setAction(ACTION_ROUTE)
            .putExtra(EXTRA_TYPE, e.type.name).putExtra(EXTRA_ADDRESS, e.btAddress),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    @SuppressLint("MissingPermission")
    fun update(state: LiveCallState, settings: RoutingSettings, label: (RouteEndpoint) -> String) {
        if (!settings.showCallNotification || !allowed()) return
        if (state.phase == CallPhase.NONE || state.phase == CallPhase.ENDED) { clear(); return }

        val g = context.graph
        val earbuds = state.available.firstOrNull { it.type == EndpointType.BLUETOOTH && g.roleOf(it) == DeviceRole.EARBUDS }
        val phone = state.available.firstOrNull { it.type == EndpointType.EARPIECE || it.type == EndpointType.WIRED_HEADSET }
        val speaker = state.available.firstOrNull { it.type == EndpointType.SPEAKER }

        val title: String
        val text: String
        when {
            state.isEmergency -> { title = "Emergency call"; text = "Smart Call Router is staying out of the way." }
            state.phase == CallPhase.RINGING -> {
                title = "Incoming call"
                text = "Answer on your watch or phone. Audio will go to " + (if (earbuds != null) "your earbuds" else "the phone") + ", never the watch."
            }
            state.switchStatus == SwitchStatus.REQUESTED -> {
                title = "Switching call audio…"; text = "Moving to ${state.switchTarget?.let(label) ?: "the preferred route"}"
            }
            state.switchStatus == SwitchStatus.FAILED -> {
                title = "Couldn't confirm the audio route"
                text = "Now on ${state.current?.let(label) ?: "unknown"}. Tap a button below or use the call screen."
            }
            else -> {
                val cur = state.current
                val onWatch = cur != null && cur.type == EndpointType.BLUETOOTH && g.roleOf(cur) == DeviceRole.WATCH
                title = if (cur == null) "Call audio: checking…" else if (onWatch) "Call audio is on the watch" else "Call audio: ${label(cur)}"
                text = state.lastDecision.ifBlank { "Earbuds first, phone fallback, watch never." }
            }
        }

        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_route)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openApp())

        if (!state.isEmergency && (state.phase == CallPhase.ACTIVE || state.phase == CallPhase.DIALING)) {
            val cur = state.current
            if (earbuds != null && !earbuds.sameAs(cur)) b.addAction(0, "Earbuds", routeAction(earbuds, 1))
            if (phone != null && !phone.sameAs(cur)) b.addAction(0, "Phone", routeAction(phone, 2))
            if (speaker != null && !speaker.sameAs(cur)) b.addAction(0, "Speaker", routeAction(speaker, 3))
        }
        nm.notify(ID_STATUS, b.build())
    }

    @SuppressLint("MissingPermission")
    fun showSuggestion(target: RouteEndpoint, reason: String) {
        if (!allowed()) return
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_route)
            .setContentTitle("Earbuds are back")
            .setContentText(reason)
            .setAutoCancel(true)
            .setTimeoutAfter(30_000)
            .addAction(0, "Move call to earbuds", routeAction(target, 4))
            .setContentIntent(openApp())
            .build()
        nm.notify(ID_SUGGEST, n)
    }

    fun clear() {
        nm.cancel(ID_STATUS)
        nm.cancel(ID_SUGGEST)
    }
}

/** Handles the route buttons in our notification (explicit, not exported). */
class RouteActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != CallNotifier.ACTION_ROUTE) return
        val g = context.graph
        val type = runCatching { EndpointType.valueOf(intent.getStringExtra(CallNotifier.EXTRA_TYPE) ?: "") }.getOrNull() ?: return
        val address = intent.getStringExtra(CallNotifier.EXTRA_ADDRESS)
        val target = g.coordinator.state.value.available.firstOrNull {
            it.type == type && (type != EndpointType.BLUETOOTH || it.btAddress.equals(address, true))
        } ?: return
        NotificationManagerCompat.from(context).cancel(CallNotifier.ID_SUGGEST)
        g.coordinator.userSelect(target)
    }
}
