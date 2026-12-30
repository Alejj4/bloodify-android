package com.bloodify.android

import android.app.Application
import android.os.Build
import com.bloodify.android.core.BloodifyNative
import java.io.File

class BloodifyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val vaultDir = File(filesDir, "vault").apply { mkdirs() }.absolutePath
        val cacheDir = File(cacheDir, "songs").apply { mkdirs() }.absolutePath
        val osVer = "Android ${Build.VERSION.RELEASE}"
        BloodifyNative.initCore(vaultDir, cacheDir, osVer)
    }
}
