# إصلاح الإشعارات (والتطبيق مقفل) — الإصدار 1.3.2

## السبب الجذري
تطبيق أندرويد **لم يكن يُهيّئ Firebase إطلاقًا**: لا يوجد `google-services.json` ولا plugin `google-services`، ولا تهيئة يدوية في الكود.
النتيجة: `FirebaseMessaging.getInstance()` كان يفشل بصمت (الأخطاء كانت مبلوعة بـ `catch`)، فلا يحصل الجهاز على رمز FCM،
فلا يُسجَّل في الخادم، فلا يجد الخادم أي جهاز أندرويد يرسل له. لذلك لا يصل شيء والتطبيق مقفل.

## الملفات المعدّلة ومساراتها (ضعها في نفس المسار بالضبط)

| # | المسار | ماذا تغيّر |
|---|--------|-----------|
| 1 | `app/src/main/kotlin/com/sami/tradingchallengetracker/SamiApplication.kt` **(ملف جديد)** | كلاس Application يهيّئ Firebase وينشئ قناة الإشعارات عند أول تشغيل للعملية، حتى لو فُتح التطبيق بسبب إشعار. |
| 2 | `app/src/main/AndroidManifest.xml` | إضافة `android:name=".SamiApplication"` في وسم `<application>`. |
| 3 | `app/src/main/kotlin/com/sami/tradingchallengetracker/util/SamiPushStandbyHelper.kt` | **الإصلاح الأساسي:** دالة `ensureFirebaseApp` تهيئ Firebase يدويًا (من `google-services.json` إن وُجد، وإلا من قيم مشروعك). جلب الرمز يعيد المحاولة تلقائيًا عند الفشل مع تسجيل الأخطاء في Logcat (وسم `SamiPush`). مزامنة الرمز مع الخادم تعيد المحاولة 5 مرات (تتحمل نوم Cloud Run) وتقرأ رمز الدخول في كل محاولة. |
| 4 | `app/src/main/kotlin/com/sami/tradingchallengetracker/util/SamiBootReceiver.kt` | إنهاء `goAsync()` دائمًا (نجاح أو فشل) بدل الانتظار للنجاح فقط. |
| 5 | `app/src/main/kotlin/com/sami/tradingchallengetracker/util/SamiUpdateReplacedReceiver.kt` | نفس إصلاح الملف السابق. |
| 6 | `build.gradle.kts` (الجذر) | إضافة plugin `com.google.gms.google-services` بدون تفعيل تلقائي. |
| 7 | `app/build.gradle.kts` | تفعيل plugin الخدمات تلقائيًا **فقط إذا وُجد** `app/google-services.json`؛ ورفع الإصدار إلى `versionCode=16` و`versionName=1.3.2` ليتثبت فوق النسخة القديمة. |
| 8 | `src/server/fcm.ts` | الخادم: تسجيل سبب أي فشل في الإرسال (كان صامتًا)، إعادة محاولة عند انتهاء التوكن، ودعم بديل لمفتاح الحساب عبر متغير البيئة `FIREBASE_SERVICE_ACCOUNT_JSON` إذا لم يعمل خادم الميتاداتا. |

## خطوة إضافية موصى بها بشدة (لأعلى درجات الضمان)
1. في Firebase Console لمشروع `gen-lang-client-0469226875` أضف تطبيق **Android** باسم الحزمة: `com.salim.tradingchallengetracker`
2. نزّل `google-services.json` وضعه في: `app/google-services.json`
3. لا حاجة لتعديل أي شيء آخر: الـ plugin سيُفعَّل تلقائيًا.

بدونه سيستخدم الكود بيانات تطبيق الويب الحالية، وقد تُرفض إن كان مفتاح API مقيّدًا للمتصفح فقط.

## كيف تتأكد أنه يعمل
1. ثبّت الإصدار 1.3.2، افتح التطبيق، سجّل الدخول، واقبل إذن الإشعارات.
2. أغلق التطبيق تمامًا (اسحبه من التطبيقات الأخيرة) وأرسل لك رسالة من حساب آخر.
3. إن لم يصل: افحص سجلات الخادم عن `[Salim FCM] Send failed` — يظهر فيها السبب الدقيق (صلاحيات الحساب، مفتاح خاطئ...).
4. بعض الهواتف (شاومي/هواوي/أوبو) تحتاج تفعيل "التشغيل التلقائي" وإيقاف توفير البطارية للتطبيق من إعدادات الهاتف.
