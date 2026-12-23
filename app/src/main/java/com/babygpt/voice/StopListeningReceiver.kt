package com.babygpt.voice

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class StopListeningReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        context.stopService(Intent(context, ListeningService::class.java))
        context.sendBroadcast(Intent(ACTION_STOPPED).setPackage(context.packageName))
    }

    companion object {
        const val ACTION_STOPPED = "com.babygpt.voice.LISTENING_STOPPED"
    }
}
