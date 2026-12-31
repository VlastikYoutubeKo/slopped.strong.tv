package cz.plain.odjezdytv

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Calendar
import kotlin.concurrent.thread

/**
 * Aktualizace z GitHubu: workflow „Odjezdy TV“ vydá po každé verzi Odjezdy OS nové APK (značka odjezdy-tv-v0.5.18,
 * u změn jen v téhle aplikaci odjezdy-tv-v0.5.18-1). Aplikace se několikrát denně podívá, APK stáhne, porovná SHA-256
 * a nainstaluje sama sebe. Jiný podpis než svůj vlastní Android nepustí.
 */
object Updater {
    private const val TAG = "OdjezdyTV"
    private const val RELEASES = "https://api.github.com/repos/VlastikYoutubeKo/slopped.strong.tv/releases?per_page=40"
    private const val MAX_SIZE = 40_000_000L
    private const val JOB = 1
    private val VERSION = Regex("""odjezdy-tv-v(\d+)\.(\d+)\.(\d+)(?:-(\d+))?""")

    /** Kolik tabulí (aplikace, spořič) je právě vidět. */
    @Volatile var visible = 0

    fun schedule(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java)
        if (js.getPendingJob(JOB) != null) return
        js.schedule(
            JobInfo.Builder(JOB, ComponentName(ctx, UpdateJob::class.java))
                .setPeriodic(2 * 60 * 60 * 1000L)
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
                .build()
        )
    }

    /** Stejný výpočet jako v build.gradle.kts. */
    fun codeOf(tag: String): Int? = VERSION.matchEntire(tag)?.groupValues?.let { (_, a, b, c, r) ->
        (a.toInt() * 10_000 + b.toInt() * 100 + c.toInt()) * 100 + (r.toIntOrNull() ?: 0)
    }

    /** Instalace tabuli zavře, proto jen když není vidět, nebo mezi 3. a 5. hodinou ráno. */
    fun mayInstall() = visible <= 0 || Calendar.getInstance().get(Calendar.HOUR_OF_DAY) in 3..4

    private fun open(url: String) = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 30_000
        setRequestProperty("User-Agent", "OdjezdyTV")
        if (responseCode != 200) throw IllegalStateException("HTTP $responseCode")
    }

    /** Najde novější vydání, stáhne ho a předá instalátoru. Volat mimo hlavní vlákno. */
    fun run(ctx: Context) {
        val installer = ctx.packageManager.packageInstaller
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val mine = ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode
        val list = JSONArray(open(RELEASES).inputStream.bufferedReader().use { it.readText() })
        val best = (0 until list.length()).map { list.getJSONObject(it) }
            .filter { !it.optBoolean("draft") && !it.optBoolean("prerelease") }
            .mapNotNull { r -> codeOf(r.getString("tag_name"))?.let { it to r } }
            .filter { it.first > mine }.maxByOrNull { it.first }?.second
        if (best == null) { Log.i(TAG, "update: $mine je nejnovější"); return }
        val assets = best.getJSONArray("assets")
        val apk = (0 until assets.length()).map { assets.getJSONObject(it) }.firstOrNull { it.getString("name").endsWith(".apk") } ?: return
        val url = apk.getString("browser_download_url")
        val want = apk.optString("digest").removePrefix("sha256:")
        check(url.startsWith("https://github.com/VlastikYoutubeKo/slopped.strong.tv/")) { "cizí adresa" }
        check(want.length == 64) { "vydání nemá SHA-256" }
        check(apk.getLong("size") in 1..MAX_SIZE) { "divná velikost" }

        val file = File(ctx.cacheDir, "update.apk")
        try {
            val sha = MessageDigest.getInstance("SHA-256")
            var total = 0L
            open(url).inputStream.use { i ->
                file.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = i.read(buf); if (n < 0) break
                        total += n; check(total <= MAX_SIZE) { "moc velké" }
                        sha.update(buf, 0, n); o.write(buf, 0, n)
                    }
                }
            }
            check(sha.digest().joinToString("") { "%02x".format(it) } == want) { "nesedí SHA-256" }
            val info = ctx.packageManager.getPackageArchiveInfo(file.path, 0)
            check(info?.packageName == ctx.packageName && info.longVersionCode > mine) { "jiný balíček nebo starší verze" }
            if (!mayInstall()) { Log.i(TAG, "update: ${best.getString("tag_name")} počká, tabule je vidět"); return }

            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(ctx.packageName)
                setSize(total)
                if (android.os.Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val id = installer.createSession(params)
            installer.openSession(id).use { s ->
                s.openWrite("base.apk", 0, total).use { o -> file.inputStream().use { it.copyTo(o) }; s.fsync(o) }
                Log.i(TAG, "update: instaluji ${best.getString("tag_name")}")
                val back = Intent(ctx, UpdateReceiver::class.java)
                s.commit(PendingIntent.getBroadcast(ctx, id, back, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE).intentSender)
            }
        } finally { file.delete() }
    }
}

class UpdateJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread(name = "update") {
            try { Updater.run(applicationContext) } catch (e: Exception) { Log.w("OdjezdyTV", "update: ${e.message}") }
            jobFinished(params, false)
        }
        return true
    }
    override fun onStopJob(params: JobParameters) = false // zkusí se to zase za dvě hodiny
}

/** Výsledek instalace. Když Android chce potvrzení, otevře se jeho dotaz (na pozadí to systém nemusí dovolit). */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        Log.i("OdjezdyTV", "update: stav $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE).orEmpty()}")
        if (status != PackageInstaller.STATUS_PENDING_USER_ACTION) return
        @Suppress("DEPRECATION")
        val ask = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
        try { ctx.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (e: Exception) { Log.w("OdjezdyTV", "update: ${e.message}") }
    }
}
