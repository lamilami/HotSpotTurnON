package com.lami.hotspotturnon

import android.app.Activity
import android.app.KeyguardManager
import android.os.Bundle
import android.util.Log

/**
 * Невидим екран, който маха заключения екран (часовника след рестарт).
 * Работи само при заключване без PIN/парола („Плъзгане“): системата го
 * премахва без намеса на човек. При PIN Android изисква въвеждане и нищо не става.
 */
class DismissKeyguardActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(true)

        val km = getSystemService(KeyguardManager::class.java)
        if (!km.isKeyguardLocked) {
            finish()
            return
        }
        km.requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                Log.i(TAG, "Заключеният екран е премахнат")
                finish()
            }

            override fun onDismissError() {
                Log.w(TAG, "Грешка при премахване на заключения екран")
                finish()
            }

            override fun onDismissCancelled() {
                Log.w(TAG, "Премахването на заключения екран е отказано")
                finish()
            }
        })
    }

    companion object {
        private const val TAG = "DismissKeyguard"
    }
}
