package com.himaya.parental
import android.app.*
import android.app.admin.DeviceAdminReceiver
import android.app.job.*
import android.content.*
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.*
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

object Config {
    const val DNS_HOST = "family.cloudflare-dns.com"
    const val VERSION = "2.0"
    const val PREFS = "himaya_prefs"
    fun topic(code: String): String {
        val h = MessageDigest.getInstance("SHA-256").digest(("himaya-v2:" + code.trim().uppercase()).toByteArray())
        return "himaya-" + h.joinToString("") { "%02x".format(it) }.substring(0, 32)
    }
    fun protected(ctx: Context): Boolean {
        val mode = Settings.Global.getString(ctx.contentResolver, "private_dns_mode") ?: ""
        val host = Settings.Global.getString(ctx.contentResolver, "private_dns_specifier") ?: ""
        return mode == "hostname" && host == DNS_HOST
    }
    fun send(ctx: Context, kind: String, title: String, msg: String, priority: Int = 3): Boolean {
        val topic = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("topic", null) ?: return false
        return try {
            val body = JSONObject().put("topic", topic).put("title", title).put("message", msg)
                .put("priority", priority).put("tags", org.json.JSONArray().put(kind)).toString()
            val c = URL("https://ntfy.sh").openConnection() as HttpURLConnection
            c.requestMethod = "POST"; c.doOutput = true; c.connectTimeout = 12000; c.readTimeout = 12000
            c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            c.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            val ok = c.responseCode in 200..299; c.disconnect(); ok
        } catch (_: Exception) { false }
    }
    fun heartbeat(ctx: Context): Boolean {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getString("topic", null) == null) return false
        val now = protected(ctx); val was = prefs.getBoolean("was_protected", false)
        val name = Build.MANUFACTURER + " " + Build.MODEL
        var ok = send(ctx, "heartbeat", "HIMAYA: نبض الجهاز",
            "الجهاز: $name\nالحماية: ${if (now) "شغالة" else "متوقفة"}\nالإصدار: $VERSION", if (now) 2 else 4)
        if (was && !now) ok = send(ctx, "alert", "تنبيه HIMAYA: توقفت الحماية",
            "تم رصد توقف إعداد DNS العائلي على جهاز $name. راجع الجهاز فوراً.", 5) && ok
        prefs.edit().putBoolean("was_protected", now).apply()
        return ok
    }
    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as JobScheduler
        js.schedule(JobInfo.Builder(77, ComponentName(ctx, HeartbeatService::class.java))
            .setPeriodic(TimeUnit.MINUTES.toMillis(15)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPersisted(true).build())
    }
}
class HeartbeatService : JobService() {
    override fun onStartJob(p: JobParameters?): Boolean { Thread { Config.heartbeat(this); jobFinished(p, false) }.start(); return true }
    override fun onStopJob(p: JobParameters?) = true
}
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) { Config.schedule(ctx) }
}
class HimayaAdminReceiver : DeviceAdminReceiver() {
    override fun onDisabled(ctx: Context, i: Intent) {
        Thread { Config.send(ctx, "alert", "تنبيه HIMAYA: أُلغيت إدارة الجهاز",
            "تم إلغاء صلاحية إدارة HIMAYA على ${Build.MANUFACTURER} ${Build.MODEL}، وقد يُحذف التطبيق.", 5) }.start()
    }
}
class MainActivity : Activity() {
    private val navy = Color.rgb(16,42,67); private val teal = Color.rgb(13,148,136); private val bg = Color.rgb(241,247,250)
    private lateinit var status: TextView; private lateinit var linkStatus: TextView
    private lateinit var codeInput: EditText; private lateinit var updateStatus: TextView
    override fun onCreate(s: Bundle?) { super.onCreate(s); Config.schedule(this); render(); checkUpdate(false) }
    override fun onResume() { super.onResume(); if (::status.isInitialized) refresh() }
    private fun render() {
        val page = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(18),dp(18),dp(18),dp(24)); setBackgroundColor(bg) }
        val hero = card(navy); hero.addView(label("حماية | HIMAYA",26,Color.WHITE,true))
        hero.addView(label("حماية الأطفال والبنات على النت — بدون VPN",14,Color.rgb(222,235,244),false)); page.addView(hero,params())
        val prot = card(Color.WHITE); prot.addView(label("حالة الحماية",18,navy,true))
        status = label("",15,Color.DKGRAY,true); prot.addView(status)
        prot.addView(label("الحظر بإعداد Private DNS العائلي بموافقة ولي الأمر.",12,Color.DKGRAY,false))
        prot.addView(btn("فتح إعدادات Private DNS") { openDns() })
        prot.addView(btn("نسخ عنوان DNS العائلي") { copyDns() }); page.addView(prot,params())
        val link = card(Color.WHITE); link.addView(label("ربط الجهاز بولي الأمر",18,navy,true))
        link.addView(label("ولي الأمر ينشئ رمز الربط من لوحة المتابعة ويُدخل هنا مرة واحدة. بعدها تصل نبضات الحالة وتنبيه فوري عند توقف الحماية.",12,Color.DKGRAY,false))
        codeInput = EditText(this).apply { hint = "رمز الربط"; textSize = 16f; gravity = Gravity.CENTER; setSingleLine(true) }
        link.addView(codeInput, LinearLayout.LayoutParams(-1,dp(52)))
        link.addView(btn("ربط الجهاز وإرسال نبض اختبار") { pair() })
        link.addView(btn("فتح لوحة ولي الأمر") { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://moalkabo.github.io/himaya/parent.html"))) })
        linkStatus = label("",12,Color.DKGRAY,false); link.addView(linkStatus); page.addView(link,params())
        val upd = card(Color.WHITE); upd.addView(label("التحديث — الإصدار ${Config.VERSION}",18,navy,true))
        updateStatus = label("",12,Color.DKGRAY,false); upd.addView(updateStatus)
        upd.addView(btn("فحص التحديث الآن") { checkUpdate(true) }); page.addView(upd,params())
        page.addView(label("حدود مهمة: DNS يحظر النطاقات المصنفة فقط ولا يفحص كل صورة داخل التطبيقات. التنبيه يحتاج إنترنت، ولا يمكن إرساله بعد حذف التطبيق نهائياً أو إغلاق الهاتف. انقطاع النبض لا يثبت الحذف. صنع بواسطة محمد جمعة — صدقة جارية.",12,Color.rgb(120,75,20),false)
            .apply { setPadding(dp(14),dp(12),dp(14),dp(12)); background = rounded(Color.rgb(255,245,225),14) })
        setContentView(ScrollView(this).apply { addView(page) }); refresh()
    }
    private fun refresh() {
        val ok = Config.protected(this)
        status.text = if (ok) "● الحماية شغالة (DNS العائلي مفعّل)" else "● الحماية غير مؤكدة — فعّل Private DNS"
        status.setTextColor(if (ok) teal else Color.rgb(180,90,30))
        linkStatus.text = if (getSharedPreferences(Config.PREFS,MODE_PRIVATE).getString("topic",null) != null)
            "حالة الربط: مربوط — نبض كل 15 دقيقة" else "حالة الربط: غير مربوط بعد"
    }
    private fun pair() {
        val code = codeInput.text.toString().trim().uppercase()
        if (code.length < 8) { toast("أدخل رمز ربط صحيح من لوحة ولي الأمر"); return }
        getSharedPreferences(Config.PREFS,MODE_PRIVATE).edit().putString("topic", Config.topic(code)).apply()
        linkStatus.text = "جارٍ إرسال نبض الاختبار..."
        Thread { val ok = Config.heartbeat(this); runOnUiThread {
            linkStatus.text = if (ok) "تم الربط، وصل نبض الاختبار لولي الأمر" else "اتحفظ الربط، بس النبض ما وصلش — اتأكد من النت"
            refresh() } }.start()
    }
    private fun checkUpdate(manual: Boolean) {
        Thread { try {
            val j = JSONObject(URL("https://moalkabo.github.io/himaya/version.json").openStream().bufferedReader().readText())
            val v = j.getString("version"); val url = j.getString("url")
            runOnUiThread { if (v != Config.VERSION) { updateStatus.text = "يوجد تحديث $v، جارٍ فتح التنزيل"
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                else updateStatus.text = "أنت على أحدث إصدار ${Config.VERSION}" }
        } catch (e: Exception) { runOnUiThread { if (manual) updateStatus.text = "تعذر فحص التحديث" } } }.start()
    }
    private fun openDns() { try { startActivity(Intent("android.settings.PRIVATE_DNS_SETTINGS")) }
        catch (_: Exception) { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) } }
    private fun copyDns() { val cm = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("HIMAYA DNS", Config.DNS_HOST)); toast("تم نسخ ${Config.DNS_HOST}") }
    private fun card(c: Int) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL
        setPadding(dp(16),dp(16),dp(16),dp(16)); background = rounded(c,18); elevation = dp(2).toFloat() }
    private fun label(s: String, size: Int, color: Int, bold: Boolean) = TextView(this).apply {
        text = s; textSize = size.toFloat(); setTextColor(color)
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        gravity = Gravity.RIGHT; textDirection = View.TEXT_DIRECTION_RTL; setPadding(0,dp(5),0,dp(5)) }
    private fun btn(s: String, a: () -> Unit) = Button(this).apply { text = s; isAllCaps = false; textSize = 14f
        setTextColor(Color.WHITE); background = rounded(teal,12); setOnClickListener { a() }
        layoutParams = LinearLayout.LayoutParams(-1,dp(48)).apply { topMargin = dp(7) } }
    private fun rounded(c: Int, r: Int) = GradientDrawable().apply { setColor(c); cornerRadius = dp(r).toFloat() }
    private fun params() = LinearLayout.LayoutParams(-1,-2).apply { bottomMargin = dp(13) }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
}
