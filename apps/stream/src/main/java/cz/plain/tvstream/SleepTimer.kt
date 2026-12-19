package cz.plain.tvstream

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * Časovač vypnutí: po uplynutí doby zastaví přehrávání a vrátí box na úvodní obrazovku systému,
 * odkud ho usne vlastní spořič / pohotovostní režim Google TV. Aplikace nemá oprávnění box skutečně vypnout.
 */
object SleepTimer {
    val presets = listOf(0, 15, 30, 45, 60, 90, 120)
    private val main = Handler(Looper.getMainLooper())
    private var endsAt = 0L
    private var app: Context? = null
    private var warn: Runnable? = null
    private var fire: Runnable? = null
    var onWarn: ((String) -> Unit)? = null

    val active get() = endsAt > SystemClock.elapsedRealtime()
    val remainingMin get() = if (active) ((endsAt - SystemClock.elapsedRealtime() + 59_999) / 60_000).toInt() else 0

    fun label(): String = if (active) "za $remainingMin min" else "vypnuto"

    fun set(ctx: Context, minutes: Int) {
        cancel()
        if (minutes <= 0) return
        app = ctx.applicationContext
        endsAt = SystemClock.elapsedRealtime() + minutes * 60_000L
        fire = Runnable { run() }.also { main.postDelayed(it, minutes * 60_000L) }
        if (minutes > 1) warn = Runnable { onWarn?.invoke("Za minutu se přehrávání vypne") }.also { main.postDelayed(it, (minutes - 1) * 60_000L) }
    }

    /** Přidá [minutes] k zbývajícímu času (nebo spustí nový odpočet); strop 12 hodin. Vrací nový zbývající čas. */
    fun add(ctx: Context, minutes: Int): Int {
        val total = ((if (active) remainingMin else 0) + minutes).coerceIn(0, 720)
        set(ctx, total)
        return total
    }

    /** Další předvolba v pořadí (vypnuto → 15 → 30 … → vypnuto). */
    fun cycle(ctx: Context): Int {
        val cur = if (active) remainingMin else 0
        val next = presets.firstOrNull { it > cur } ?: 0
        set(ctx, next)
        return next
    }

    fun cancel() {
        fire?.let { main.removeCallbacks(it) }; warn?.let { main.removeCallbacks(it) }
        fire = null; warn = null; endsAt = 0L
    }

    private fun run() {
        endsAt = 0L; fire = null
        Playback.stop()
        try {
            app?.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) { /* na pozadí to systém nemusí dovolit; přehrávání je každopádně zastaveno */ }
    }
}
