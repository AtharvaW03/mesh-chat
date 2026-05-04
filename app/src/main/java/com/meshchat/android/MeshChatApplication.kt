package com.meshchat.android

import android.app.Application
import android.util.Log
import com.meshchat.android.service.MeshServicePreferences

class MeshChatApplication : Application() {

    companion object {
        private const val TAG = "MeshChatApplication"
    }

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "MeshChat v${BuildConfig.VERSION_NAME} starting")
        MeshServicePreferences.init(this)
    }
}
