package com.himaya.parental

import android.Manifest
import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable

class MainActivity : Activity() {
    private val navy = Color.rgb(16, 42, 67)
    private val teal = Color.rgb(22, 160, 133)
    private val pale = Color.rgb(241, 247, 250)
    private lateinit var statusText: TextView
    private lateinit var dnsText: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createNotificationChannel()
        requestNotificationPermissionIfNeeded()
        renderHome()
    }

    private fun renderHome() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(pale)
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(20), dp(18), dp(20), dp(20))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(navy, 22)
            setPadding(dp(20), dp(22), dp(20), dp(22))
        }
        header.addView(text("حماية | HIMAYA", 25, Color.WHITE, true))
        header.addView(text("مساحة أكثر أماناً للأطفال على الإنترنت", 14, Color.rgb(218,230,240), false).apply {
            setPadding(0, dp(7), 0, 0)
        })
        root.addView(header, matchWrap())

        val statusCard = card()
        statusCard.addView(text("حالة الحماية", 17, navy, true))
        statusText = text("", 15, Color.DKGRAY, true).apply { setPadding(0, dp(12), 0, dp(4)) }
        statusCard.addView(statusText)
        dnsText = text("", 13, Color.DKGRAY, false)
        statusCard.addView(dnsText)
        root.addView(statusCard, paramsTop())

        val setupCard = card()
        setupCard.addView(text("إعداد الحظر بدون VPN أو Proxy", 17, navy, true))
        setupCard.addView(text(
            "يستخدم هذا الإصدار إعداد Private DNS في Android. يلزم تفعيل اسم مزوّد DNS يدوياً من إعدادات الهاتف؛ التطبيق لا يغيّر إعداد DNS المحمي بصمت.",
            13, Color.DKGRAY, false
        ).apply { setPadding(0, dp(10), 0, dp(12)) })
        setupCard.addView(actionButton("نسخ عنوان DNS العائلي") { copyDns() })
        setupCard.addView(actionButton("فتح إعدادات Private DNS") { openPrivateDnsSettings() })
        setupCard.addView(actionButton("إرشادات التفعيل") { showSetupGuide() })
        root.addView(setupCard, paramsTop())

        val parentCard = card()
        parentCard.addView(text("تنبيهات ولي الأمر", 17, navy, true))
        parentCard.addView(text(
            "هذا الإصدار الأولي يعرض إشعارات محلية فقط. لإرسال SMS أو اتصال إلى ولي الأمر، يلزم ربط خادم موثّق وخدمة رسائل/اتصالات خارجية، مع موافقة ولي الأمر وإعداد رقم الاستقبال.",
            13, Color.DKGRAY, false
        ).apply { setPadding(0, dp(10), 0, dp(12)) })
        parentCard.addView(actionButton("إرسال إشعار تجريبي على هذا الهاتف") {
            showLocalNotification("HIMAYA", "تم تشغيل اختبار التنبيهات.")
            Toast.makeText(this, "تم إرسال الإشعار التجريبي محلياً", Toast.LENGTH_SHORT).show()
        })
        root.addView(parentCard, paramsTop())

        val limitations = text(
            "مهم: Private DNS يحظر النطاقات المصنّفة لدى مزوّد الخدمة، لكنه لا يفحص كل صورة أو فيديو داخل التطبيقات. كما أن التطبيق العادي لا يستطيع منع حذفه أو اكتشاف حذفه بعد وقوعه. لهذه الوظائف يلزم تسجيل الجهاز مسبقاً كجهاز مُدار (Device Owner) أو استخدام أدوات الرقابة الأبوية الرسمية.",
            12, Color.rgb(120, 75, 20), false
        ).apply {
            setPadding(dp(14), dp(12), dp(14), dp(12))
            background = rounded(Color.rgb(255, 245, 225), 14)
        }
        root.addView(limitations, paramsTop())

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        updateStatus()
    }

    private fun updateStatus() {
        val resolver = contentResolver
        val mode = try { Settings.Global.getString(resolver, "private_dns_mode") } catch (_: Exception) { null }
        val specifier = try { Settings.Global.getString(resolver, "private_dns_specifier") } catch (_: Exception) { null }
        val network = isOnline()
        val enabled = mode == "hostname" && specifier == DNS_HOST
        statusText.text = if (enabled) "● تم رصد إعداد DNS العائلي" else "● لم يتم تأكيد إعداد DNS العائلي"
        statusText.setTextColor(if (enabled) teal else Color.rgb(180, 90, 30))
        dnsText.text = "الشبكة: ${if (network) "متصل" else "غير متصل"}\\nإعداد Private DNS: ${mode ?: "غير معروف"}\\nاسم المزوّد: ${specifier ?: "غير محدد"}"
    }

    private fun isOnline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun copyDns() {
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        clipboard.setPrimaryClip(android.content.ClipData.newPlainText("HIMAYA Family DNS", DNS_HOST))
        Toast.makeText(this, "تم نسخ عنوان DNS. الصقه في إعدادات Private DNS.", Toast.LENGTH_LONG).show()
    }

    private fun openPrivateDnsSettings() {
        try {
            startActivity(Intent("android.settings.PRIVATE_DNS_SETTINGS"))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
        }
    }

    private fun showSetupGuide() {
        android.app.AlertDialog.Builder(this)
            .setTitle("تفعيل الحماية")
            .setMessage(
                "1) اضغط نسخ عنوان DNS العائلي.\\n" +
                "2) افتح إعدادات Private DNS.\\n" +
                "3) اختر اسم مضيف مزوّد DNS الخاص.\\n" +
                "4) الصق: $DNS_HOST\\n" +
                "5) احفظ الإعداد.\\n" +
                "6) ارجع إلى HIMAYA واضغط تحديث التطبيق بإعادة فتحه للتحقق.\\n\\n" +
                "قد تختلف أسماء القوائم حسب الشركة وإصدار Android. إذا لم يتصل الهاتف بالإنترنت، أعد Private DNS إلى تلقائي."
            )
            .setPositiveButton("حسناً", null)
            .show()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "تنبيهات HIMAYA", NotificationManager.IMPORTANCE_DEFAULT)
            (getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 20)
        }
    }

    private fun showLocalNotification(title: String, body: String) {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val builder = if (Build.VERSION.SDK_INT >= 26)
            android.app.Notification.Builder(this, CHANNEL_ID)
        else android.app.Notification.Builder(this)
        val notification = builder
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .build()
        manager.notify(1001, notification)
    }

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16), dp(16), dp(16), dp(16))
        background = rounded(Color.WHITE, 18)
        elevation = dp(2).toFloat()
    }

    private fun actionButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setTextColor(Color.WHITE)
            background = rounded(teal, 14)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnClickListener { action() }
            layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) }
        }

    private fun text(value: String, size: Int, color: Int, bold: Boolean): TextView =
        TextView(this).apply {
            text = value
            textSize = size.toFloat()
            setTextColor(color)
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.RIGHT
            textDirection = View.TEXT_DIRECTION_RTL
            setLineSpacing(dp(3).toFloat(), 1f)
        }

    private fun rounded(color: Int, radius: Int): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = dp(radius).toFloat() }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun matchWrap() = LinearLayout.LayoutParams(-1, -2)
    private fun paramsTop() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) }

    companion object {
        private const val DNS_HOST = "family.cloudflare-dns.com"
        private const val CHANNEL_ID = "himaya_alerts"
    }
}
