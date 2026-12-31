package com.example.receiver

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import com.example.MainActivity

/**
 * BroadcastReceiver for secret dialer codes.
 * Dialing *#*#7377#*#* (PERS) or *#*#1234#*#* in the phone keypad
 * immediately opens Persona even if its icon is hidden from launcher.
 */
class SecretCodeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context?, intent: Intent?) {
        if (context == null) return
        Log.i("SecretCodeReceiver", "Secret code dialed! Launching Persona activity...")

        // Optionally ensure the launcher alias can be restored if user wants
        try {
            val launchIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
                putExtra("opened_via_secret_code", true)
            }
            context.startActivity(launchIntent)
        } catch (e: Exception) {
            Log.e("SecretCodeReceiver", "Failed to launch MainActivity from secret code", e)
        }
    }
}
