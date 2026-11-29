package com.sami.tradingchallengetracker.util

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import org.json.JSONObject
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.UUID
import kotlin.concurrent.thread

object SamiPushStandbyHelper {
    const val PREFS_NAME = "salim_native_prefs"
    const val CHANNEL_ID = "sami_channel_messages_v2"
    private const val TAG = "SamiPush"

    // قيم مشروع Firebase (من firebase-applet-config.json). تُستخدم فقط إذا لم يوجد ملف google-services.json.
    private const val FB_API_KEY = "AIzaSyBwf9n0PLEcwECAAEhtx4Q4yD_IBXh3NW4"
    private const val FB_APP_ID = "1:664521829167:web:81dbc6766ec8c3f3d04fda"
    private const val FB_PROJECT_ID = "gen-lang-client-0469226875"
    private const val FB_SENDER_ID = "664521829167"
    private const val FB_STORAGE_BUCKET = "gen-lang-client-0469226875.firebasestorage.app"

    const val DEFAULT_SERVER_URL = "https://ais-pre-puwra2x2ecorh5lpokb4yk-10636202368.europe-west3.run.app"

    fun ensureNotificationChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            try {
                val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                val soundUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
                val audioAttrs = AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .setUsage(AudioAttributes.USAGE_NOTIFICATION_COMMUNICATION_INSTANT)
                    .build()
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "رسائل وتنبيهات سالم",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "إشعارات الدردشة والتوصيات وتحديثات منصة Salim"
                    enableVibration(true)
                    vibrationPattern = longArrayOf(0, 200, 100, 200)
                    enableLights(true)
                    setShowBadge(true)
                    lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                    setSound(soundUri, audioAttrs)
                }
                manager.createNotificationChannel(channel)
            } catch (_: Throwable) {}
        }
    }

    fun getOrCreateDeviceId(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val existing = prefs.getString("device_id", null)
        if (!existing.isNullOrBlank()) return existing
        val generated = "and_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        prefs.edit().putString("device_id", generated).apply()
        return generated
    }

    fun getServerBase(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString("remote_server_url", "")?.trim() ?: ""
        return if (saved.startsWith("https://")) saved.trimEnd('/') else DEFAULT_SERVER_URL
    }

    /**
     * تهيئة Firebase يدويًا. هذا هو الإصلاح الجذري:
     * قبل ذلك لم يكن هناك google-services.json ولا تهيئة يدوية، فكان FirebaseMessaging.getInstance()
     * يفشل بصمت ولا يحصل الجهاز على أي رمز إشعارات.
     */
    @Synchronized
    fun ensureFirebaseApp(context: Context): Boolean {
        return try {
            val app = context.applicationContext
            if (FirebaseApp.getApps(app).isNotEmpty()) return true
            // أولوية لملف google-services.json إن وُجد (يُولّد موارد google_app_id ...)
            val options = FirebaseOptions.fromResource(app)
                ?: FirebaseOptions.Builder()
                    .setApiKey(FB_API_KEY)
                    .setApplicationId(FB_APP_ID)
                    .setProjectId(FB_PROJECT_ID)
                    .setGcmSenderId(FB_SENDER_ID)
                    .setStorageBucket(FB_STORAGE_BUCKET)
                    .build()
            FirebaseApp.initializeApp(app, options)
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Firebase init failed", t)
            FirebaseApp.getApps(context.applicationContext).isNotEmpty()
        }
    }

    fun ensureFirebaseStandby(
        context: Context,
        onFinished: (() -> Unit)? = null,
        onTokenReady: ((String) -> Unit)? = null
    ) {
        val app = context.applicationContext
        ensureNotificationChannel(app)
        if (!ensureFirebaseApp(app)) {
            onFinished?.invoke()
            return
        }
        fetchToken(app, 0, onFinished, onTokenReady)
    }

    private fun fetchToken(
        app: Context,
        attempt: Int,
        onFinished: (() -> Unit)?,
        onTokenReady: ((String) -> Unit)?
    ) {
        try {
            val fm = FirebaseMessaging.getInstance()
            fm.isAutoInitEnabled = true
            fm.token.addOnCompleteListener { task ->
                val token = if (task.isSuccessful) task.result else null
                if (!token.isNullOrBlank()) {
                    Log.i(TAG, "FCM token acquired")
                    app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                        .edit()
                        .putString("fcm_token", token)
                        .apply()
                    syncTokenToServerInBackground(app, token)
                    try { onTokenReady?.invoke(token) } catch (_: Throwable) {}
                } else {
                    Log.w(TAG, "FCM token fetch failed (attempt ${attempt + 1})", task.exception)
                    if (attempt < 5) {
                        Handler(Looper.getMainLooper()).postDelayed({
                            fetchToken(app, attempt + 1, null, onTokenReady)
                        }, 15000L * (attempt + 1))
                    }
                }
                try { onFinished?.invoke() } catch (_: Throwable) {}
            }
        } catch (t: Throwable) {
            Log.e(TAG, "FCM standby error", t)
            try { onFinished?.invoke() } catch (_: Throwable) {}
        }
    }

    fun syncTokenToServerInBackground(context: Context, rawToken: String?) {
        val token = rawToken?.trim().orEmpty()
        if (token.isEmpty()) return
        val app = context.applicationContext

        thread(isDaemon = true) {
            val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val userIdStr = prefs.getString("active_user_id", "")?.trim() ?: ""
            val userId = userIdStr.toLongOrNull() ?: 0L
            if (userId <= 0L) return@thread

            val username = prefs.getString("active_username", "")?.trim() ?: ""
            val deviceId = getOrCreateDeviceId(app)
            val serverBase = getServerBase(app)
            val endpoint = "$serverBase/api/fcm/register"

            // إعادة المحاولة عند فشل الشبكة أو نوم الخادم (Cloud Run قد يحتاج وقتًا للاستيقاظ)
            var attempt = 0
            while (attempt < 5) {
                var code = -1
                try {
                    // نقرأ رمز المصادقة في كل محاولة لأنه قد يصل متأخرًا من الواجهة
                    val authToken = prefs.getString("active_auth_token", "")?.trim() ?: ""
                    val sessionJson = JSONObject().apply {
                        put("id", userId)
                        put("username", username)
                        put("displayName", username)
                        put("role", if (userId == 1L) "owner" else "user")
                        put("isGuest", false)
                    }.toString()
                    val bodyJson = JSONObject().apply {
                        put("token", token)
                        put("deviceId", deviceId)
                        put("platform", "android")
                        put("deviceModel", "${Build.MANUFACTURER} ${Build.MODEL}".trim().take(100))
                    }.toString()

                    val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        connectTimeout = 20000
                        readTimeout = 30000
                        doOutput = true
                        setRequestProperty("Content-Type", "application/json; charset=utf-8")
                        setRequestProperty("x-sami-session", URLEncoder.encode(sessionJson, "UTF-8"))
                        if (authToken.isNotBlank()) {
                            setRequestProperty("Authorization", "Bearer $authToken")
                        }
                    }
                    OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { writer ->
                        writer.write(bodyJson)
                        writer.flush()
                    }
                    code = conn.responseCode
                    conn.disconnect()
                } catch (t: Throwable) {
                    Log.w(TAG, "Token sync error", t)
                }
                if (code in 200..299) {
                    Log.i(TAG, "Token registered on server for user $userId")
                    prefs.edit().putString("fcm_synced_for", "$userId:$token").apply()
                    return@thread
                }
                Log.w(TAG, "Token sync failed with code $code (attempt ${attempt + 1})")
                attempt++
                try { Thread.sleep(4000L * attempt) } catch (_: InterruptedException) { return@thread }
            }
        }
    }
}
