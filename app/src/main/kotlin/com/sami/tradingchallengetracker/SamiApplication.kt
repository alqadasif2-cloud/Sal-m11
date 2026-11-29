package com.sami.tradingchallengetracker

import android.app.Application
import com.sami.tradingchallengetracker.util.SamiPushStandbyHelper

/**
 * يعمل قبل أي Activity أو Service (حتى لو فُتح التطبيق بسبب وصول إشعار والتطبيق مقفل).
 * هنا نهيّئ Firebase يدويًا وننشئ قناة الإشعارات، لأن مشروعك لم يكن يهيّئ Firebase إطلاقًا.
 */
class SamiApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        SamiPushStandbyHelper.ensureFirebaseApp(this)
        SamiPushStandbyHelper.ensureNotificationChannel(this)
    }
}
