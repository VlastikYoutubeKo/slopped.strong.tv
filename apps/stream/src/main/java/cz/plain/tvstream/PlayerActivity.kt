package cz.plain.tvstream

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Přehrávač: video vrstva, rádio vrstva (vizualizér, právě hraje) a společná info lišta. Přehrávač samotný je
 * sdílený ([Playback]); tahle obrazovka ho jen ukazuje a ovládá. Rozhoduje se podle skutečných stop streamu, ne podle adresy.
 *
 * Ovládání: ▲▼ / CH± přepnutí kanálu (živě), ◀▶ posun ±10 s (filmy), OK info lišta / možnosti, Zpět konec.
 */
@OptIn(UnstableApi::class)
class PlayerActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var video: PlayerView
    private lateinit var radio: RadioView
    private lateinit var bar: InfoBar
    private lateinit var spinner: ProgressBar
    private lateinit var dimmer: View
    private lateinit var overlay: FrameLayout
    private lateinit var diag: TextView
    private var optionsOpen = false
    private var guideOpen = false
    private lateinit var guide: FrameLayout
    private lateinit var guideList: RecyclerView
    /** Pravý panel průvodce: program zaostřeného kanálu (TiviMate: seznam kanálů vlevo, rozpis vpravo). */
    private val guideSched by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private val guideAdapter = SimpleAdapter<LiveItem>({ c -> GuideRow(c) }) { v, it, _ -> (v as GuideRow).bind(it) }
    private var dimmed = false
    private var seekAccum = 0L
    private val digits = StringBuilder()
    private lateinit var numView: TextView
    private val commitDigits = Runnable { commitNumber() }
    private val sp get() = Playback

    private val listener = object : Playback.Listener() {
        override fun onItem(item: PlayItem?) { if (item == null) { if (!finishing) finish() } else { bindItem(item) } }
        override fun onMode(mode: Playback.Mode) { applyMode() }
        override fun onState(state: Playback.State, error: String?) { applyState(state, error) }
        override fun onNowPlaying(np: NowPlaying) { radio.bind(np); updateProgram() }
        override fun onDiagnostics() { if (Settings.diagnostics) refreshDiag() }
        override fun onPending(item: PlayItem) { bindItem(item); bar.show() }
    }
    private var finishing = false
    private val epgListener: (String?) -> Unit = { bar.bind(); updateProgram() }
    private var epg: EpgStore? = null

    private val tickRun = object : Runnable {
        override fun run() {
            bar.tick()
            if (Playback.item?.live == false) Playback.tickProgress()
            if (Settings.diagnostics) refreshDiag()
            main.postDelayed(this, 1000)
        }
    }
    private val dimRun = Runnable { setDim(true) }
    private val shiftRun = object : Runnable { override fun run() { radio.shiftRandom(); main.postDelayed(this, 60_000) } }

    override fun attachBaseContext(base: android.content.Context) { super.attachBaseContext(UiScale.wrap(base)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Settings.init(this); UserData.init(this); Library.init(this); Playback.init(this)
        if (Playback.item == null) { finish(); return }

        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        video = PlayerView(this).apply { useController = false; setShutterBackgroundColor(Color.BLACK); keepScreenOn = true; player = Playback.player }
        radio = RadioView(this)
        spinner = ProgressBar(this).apply { isIndeterminate = true; indeterminateTintList = android.content.res.ColorStateList.valueOf(Design.accent); visibility = View.GONE }
        bar = InfoBar()
        numView = label(Typo.DISPLAY, Design.TEXT, 600, mono = true).apply {
            visibility = View.GONE; setPadding(dp(22), dp(10), dp(22), dp(10)); background = Design.glass(this@PlayerActivity, Design.R_CTRL, solid = true)
        }
        dimmer = View(this).apply { setBackgroundColor(Color.BLACK); alpha = 0f; visibility = View.GONE }
        diag = label(Typo.CAPTION, Design.TEXT, 400, mono = true, lines = 0).apply {
            setPadding(dp(14), dp(10), dp(14), dp(10)); background = Design.glass(this@PlayerActivity, Design.R_CTRL, solid = true); visibility = View.GONE
        }
        overlay = FrameLayout(this).apply { visibility = View.GONE; setBackgroundColor(Design.withAlpha(Color.BLACK, 0.55f)); isClickable = true }
        guideList = RecyclerView(this).apply {
            layoutManager = FocusLayoutManager(this@PlayerActivity, LinearLayoutManager.VERTICAL, 0.4f)
            adapter = guideAdapter; itemAnimator = null; overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = false; clipToPadding = false; setPadding(dp(Sp.XL), dp(Sp.L), dp(Sp.M), dp(Sp.L))
        }
        guide = FrameLayout(this).apply {
            visibility = View.GONE
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(Design.withAlpha(Color.BLACK, 0.92f), Design.withAlpha(Color.BLACK, 0.84f), Design.withAlpha(Color.BLACK, 0.62f)))
            addView(guideList, FrameLayout.LayoutParams(dp(560), MATCH_PARENT))
            addView(guideSched, FrameLayout.LayoutParams(dp(560), WRAP_CONTENT, Gravity.CENTER_VERTICAL).apply { marginStart = dp(620) })
        }

        root.addView(video, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(radio, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(spinner, FrameLayout.LayoutParams(dp(56), dp(56), Gravity.CENTER))
        root.addView(bar.view, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM))
        root.addView(numView, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(dp(Sp.XXXL), dp(Sp.XXXL), 0, 0) })
        root.addView(diag, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(dp(Sp.XL), dp(Sp.XL), dp(Sp.XL), 0) })
        root.addView(dimmer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(guide, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        root.addView(overlay, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        setContentView(root)
        applyAspect()
    }

    override fun onStart() {
        super.onStart()
        if (Playback.item == null) { finish(); return }
        Playback.listeners += listener
        bindItem(Playback.item!!)
        applyMode(); applyState(Playback.state, Playback.error); radio.bind(Playback.nowPlaying)
        video.player = Playback.player
        if (Playback.mode != Playback.Mode.AUDIO && Playback.item?.live != null && Playback.state == Playback.State.PAUSED && Playback.item?.live == true) Playback.player.playWhenReady = true
        main.post(tickRun)
        if (Settings.diagnostics) { diag.visibility = View.VISIBLE; refreshDiag() } else diag.visibility = View.GONE
        wake()
    }

    override fun onStop() {
        super.onStop()
        Playback.listeners -= listener
        epg?.listeners?.remove(epgListener); epg = null
        main.removeCallbacksAndMessages(null)
        Playback.tickProgress()
        // Rádio může hrát dál na pozadí (volitelně); video se na pozadí zastaví, ať neběží dekodér ani síť.
        val keep = Playback.mode == Playback.Mode.AUDIO && Settings.radioBackground
        if (!keep && !isFinishing) Playback.player.playWhenReady = false
        video.player = null
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        when {
            optionsOpen -> closeOptions()
            guideOpen -> closeGuide()
            bar.visible && Playback.item?.live == true && false -> bar.hide()
            else -> {
                val keep = (Playback.mode == Playback.Mode.AUDIO && Settings.radioBackground) || intent.getBooleanExtra(EXTRA_FROM_PREVIEW, false)
                finishing = true
                if (!keep) Playback.stop()
                finish()
            }
        }
    }

    // ---------------------------------------------------------------- stav

    private fun bindItem(item: PlayItem) {
        radio.bindStation(item)
        bar.bind()
        epg?.listeners?.remove(epgListener)
        epg = item.liveItem?.let { Library.epgOf(it) }?.also { it.listeners += epgListener }
        updateProgram()
        applyMode()
    }

    /** Pořad z EPG pro stanici, která nehlásí skladby (nikdy nepřepíše skladbu). */
    private fun updateProgram() {
        if (Playback.pending != null) return
        val li = Playback.item?.liveItem ?: return
        if (Playback.item?.kind == ChannelKind.RADIO) Playback.setProgram(epg?.now(li.ch)?.title)
    }

    private fun applyMode() {
        val item = Playback.item
        val audio = Playback.mode == Playback.Mode.AUDIO ||
            (Playback.mode == Playback.Mode.UNKNOWN && item?.kind == ChannelKind.RADIO)
        radio.visibility = if (audio) View.VISIBLE else View.GONE
        video.visibility = if (audio) View.INVISIBLE else View.VISIBLE
        radio.setMode(Settings.vizMode)
        if (audio) { main.removeCallbacks(shiftRun); main.postDelayed(shiftRun, 60_000); armDim() } else { main.removeCallbacks(shiftRun); setDim(false) }
        bar.view.visibility = if (audio) View.GONE else View.VISIBLE
        if (audio) bar.hide()
    }

    private fun applyState(state: Playback.State, error: String?) {
        val busy = state == Playback.State.LOADING || state == Playback.State.BUFFERING
        spinner.visibility = if (busy && radio.visibility != View.VISIBLE) View.VISIBLE else View.GONE
        val err = state == Playback.State.ERROR
        radio.setState(when { err -> error; busy -> error ?: "Načítám…"; state == Playback.State.PAUSED -> "Pozastaveno"; else -> null }, err)
        bar.status(when { err -> error; busy -> error ?: "Načítám…"; state == Playback.State.PAUSED -> "Pozastaveno"; else -> null }, err)
        if (err || busy || state == Playback.State.PAUSED) { if (Playback.mode != Playback.Mode.AUDIO) bar.show(keep = true) }
        // Konec filmu / epizody.
        if (state == Playback.State.IDLE && Playback.item != null && Playback.item?.live == false && Playback.player.playbackState == androidx.media3.common.Player.STATE_ENDED) {
            finishing = true; Playback.stop(); finish()
        }
    }

    private fun applyAspect() {
        video.resizeMode = when (Settings.aspect) { "fill" -> AspectRatioFrameLayout.RESIZE_MODE_FILL; "zoom" -> AspectRatioFrameLayout.RESIZE_MODE_ZOOM; else -> AspectRatioFrameLayout.RESIZE_MODE_FIT }
    }

    private fun refreshDiag() {
        diag.text = Playback.diagnostics().joinToString("\n") { (k, v) -> "%-17s %s".format(k, v) }
    }

    // ---------------------------------------------------------------- ochrana obrazovky (rádio)

    private fun armDim() {
        main.removeCallbacks(dimRun)
        if (Playback.mode == Playback.Mode.AUDIO && Settings.radioDim) main.postDelayed(dimRun, 90_000)
    }

    private fun setDim(on: Boolean) {
        if (on == dimmed) return
        dimmed = on
        if (on) { dimmer.visibility = View.VISIBLE; dimmer.animate().alpha(0.62f).setDuration(if (Design.reducedMotion) 0 else 1800).start() }
        else dimmer.animate().alpha(0f).setDuration(if (Design.reducedMotion) 0 else 250).withEndAction { dimmer.visibility = View.GONE }.start()
    }

    private fun wake() { setDim(false); armDim() }

    // ---------------------------------------------------------------- ovládání

    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        if (e.action == KeyEvent.ACTION_DOWN) wake()
        return super.dispatchKeyEvent(e)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (optionsOpen || guideOpen) return super.onKeyDown(keyCode, event)
        val item = Playback.item ?: return super.onKeyDown(keyCode, event)
        val digit = when (keyCode) { in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0; in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0; else -> -1 }
        if (digit >= 0 && item.live && Playback.queue.isNotEmpty()) { enterDigit(digit); return true }
        if (keyCode == KeyEvent.KEYCODE_LAST_CHANNEL && item.live) { Playback.zapLast(); return true }
        if (digits.isNotEmpty() && (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)) { commitNumber(); return true }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP ->
                if (item.live) zap(-1) else bar.show()
            KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN ->
                if (item.live) zap(+1) else bar.show()
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MEDIA_REWIND -> if (!item.live) seekBy(-10_000) else if (Playback.queue.size > 1) showGuide() else bar.show()
            KeyEvent.KEYCODE_GUIDE, KeyEvent.KEYCODE_TV_INPUT -> if (item.live && Playback.queue.size > 1) showGuide() else return super.onKeyDown(keyCode, event)
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> if (!item.live) seekBy(10_000) else bar.show()
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_MEDIA_PLAY, KeyEvent.KEYCODE_MEDIA_PAUSE -> Playback.togglePause()
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_INFO -> {
                if (Playback.mode == Playback.Mode.AUDIO || keyCode == KeyEvent.KEYCODE_MENU || bar.visible) showOptions() else bar.show()
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    private fun seekBy(deltaMs: Long) {
        val p = Playback.player
        val d = p.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        p.seekTo((p.currentPosition + deltaMs).coerceIn(0, d))
        bar.show(); bar.tick()
    }

    /** Číselná volba kanálu: číslice se sbírají a po chvilce (nebo OK) se přepne na kanál s tímto číslem ve frontě. */
    private fun enterDigit(d: Int) {
        if (digits.length >= 4) digits.clear()
        digits.append(d)
        numView.text = digits.toString(); numView.visibility = View.VISIBLE
        main.removeCallbacks(commitDigits); main.postDelayed(commitDigits, 1500)
    }

    private fun commitNumber() {
        main.removeCallbacks(commitDigits)
        val n = digits.toString().toIntOrNull(); digits.clear()
        numView.visibility = View.GONE
        if (n == null) return
        val idx = Playback.queue.indexOfFirst { it.ch.number == n }
        if (idx >= 0) Playback.zapTo(idx) else Toast.makeText(this, "Kanál $n neexistuje", Toast.LENGTH_SHORT).show()
    }

    private fun zap(dir: Int) {
        if (Playback.queue.isEmpty()) { bar.show(); return }
        Playback.zap(dir)
    }

    // ---------------------------------------------------------------- menu možností

    private fun showOptions() {
        val item = Playback.item ?: return
        val audio = Playback.mode == Playback.Mode.AUDIO
        val entries = ArrayList<MenuEntry>()
        val playing = Playback.state == Playback.State.PLAYING
        entries += MenuEntry(if (playing) "Pozastavit" else "Přehrát", if (playing) R.drawable.ic_pause else R.drawable.ic_play) { Playback.togglePause() }
        if (item.live && Playback.queue.size > 1) {
            entries += MenuEntry("Předchozí ${if (item.kind == ChannelKind.RADIO) "stanice" else "kanál"}", R.drawable.ic_prev) { zap(-1) }
            entries += MenuEntry("Další ${if (item.kind == ChannelKind.RADIO) "stanice" else "kanál"}", R.drawable.ic_next) { zap(+1) }
        }
        item.liveItem?.let { li ->
            val fav = li.favorite
            entries += MenuEntry(if (fav) "Odebrat z oblíbených" else "Přidat do oblíbených", if (fav) R.drawable.ic_star_outline else R.drawable.ic_star) { UserData.toggleFavorite(li.key) }
        }
        if (audio) {
            val modes = listOf("orb" to "Zářící koule", "bars" to "Spektrum", "wave" to "Vlna", "off" to "Vypnuto")
            entries += MenuEntry("Vizualizace", R.drawable.ic_equalizer, detail = modes.first { it.first == Settings.vizMode }.second) {
                val next = modes[(modes.indexOfFirst { it.first == Settings.vizMode } + 1) % modes.size]
                Settings.vizMode = next.first; radio.setMode(next.first)
            }
            entries += MenuEntry("Zobrazit video", R.drawable.ic_tv) { Playback.forceAudio(false) }
        } else {
            entries += MenuEntry("Jen zvuk", R.drawable.ic_volume) { Playback.forceAudio(true) }
            val aspects = listOf("fit" to "Přizpůsobit", "fill" to "Vyplnit", "zoom" to "Přiblížit")
            entries += MenuEntry("Poměr stran", R.drawable.ic_grid, detail = aspects.first { it.first == Settings.aspect }.second) {
                Settings.aspect = aspects[(aspects.indexOfFirst { it.first == Settings.aspect } + 1) % aspects.size].first; applyAspect()
            }
        }
        entries += MenuEntry("+15 min do vypnutí", R.drawable.ic_refresh, detail = SleepTimer.label()) { sleepAdd(15) }
        entries += MenuEntry("Časovač vypnutí…", R.drawable.ic_refresh) { showSleepMenu() }
        entries += MenuEntry("Diagnostika", R.drawable.ic_info, detail = if (Settings.diagnostics) "zapnuto" else "vypnuto") {
            Settings.diagnostics = !Settings.diagnostics; diag.visibility = if (Settings.diagnostics) View.VISIBLE else View.GONE; if (Settings.diagnostics) refreshDiag()
        }
        if (Playback.state == Playback.State.ERROR) entries += MenuEntry("Zkusit znovu", R.drawable.ic_refresh) { Playback.play(item) }
        entries += MenuEntry("Zastavit a zavřít", R.drawable.ic_close, danger = true) { finishing = true; Playback.stop(); finish() }

        showEntries(item.title, item.subtitle, entries)
    }

    private fun sleepAdd(min: Int) {
        SleepTimer.onWarn = { msg -> Toast.makeText(applicationContext, msg, Toast.LENGTH_LONG).show() }
        Toast.makeText(this, "Přehrávání se vypne za ${SleepTimer.add(this, min)} min", Toast.LENGTH_SHORT).show()
    }

    private fun showSleepMenu() {
        val e = ArrayList<MenuEntry>()
        e += MenuEntry("+15 min", R.drawable.ic_add, detail = SleepTimer.label()) { sleepAdd(15); showSleepMenu() }
        listOf(30, 60, 90, 120).forEach { m -> e += MenuEntry("$m min", 0) { SleepTimer.set(this, m); sleepAdd(0) } }
        e += MenuEntry("Vlastní čas…", R.drawable.ic_edit) { showSleepPicker() }
        if (SleepTimer.active) e += MenuEntry("Zrušit časovač", R.drawable.ic_close, danger = true) { SleepTimer.cancel(); Toast.makeText(this, "Časovač vypnutí zrušen", Toast.LENGTH_SHORT).show() }
        showEntries("Vypnout za", SleepTimer.label(), e)
    }

    /** Vlastní čas: ▲▼ ±15 min, ◀▶ ±1 min, OK potvrdí. */
    private fun showSleepPicker() {
        var minutes = if (SleepTimer.active) SleepTimer.remainingMin else 30
        val value = label(Typo.DISPLAY, Design.TEXT, 600, mono = true).apply { gravity = Gravity.CENTER }
        fun refresh() { value.text = "$minutes min" }
        refresh()
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            background = Design.glass(this@PlayerActivity, Design.R_LG, solid = true); setPadding(dp(40), dp(Sp.XL), dp(40), dp(Sp.XL))
            addView(label(Typo.TITLE, Design.TEXT, 600).apply { text = "Vypnout za" })
            addView(value, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(Sp.L) })
            addView(label(Typo.SMALL, Design.TEXT2, 400).apply { text = "▲▼ ±15 min    ◀▶ ±1 min    OK potvrdit" }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(Sp.L) })
            isFocusable = true
            Design.focusable(this, Design.R_LG, 1f)
            onKey(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT) { code ->
                minutes = (minutes + when (code) { KeyEvent.KEYCODE_DPAD_UP -> 15; KeyEvent.KEYCODE_DPAD_DOWN -> -15; KeyEvent.KEYCODE_DPAD_RIGHT -> 1; else -> -1 }).coerceIn(1, 720)
                refresh(); true
            }
            setOnClickListener { closeOptions(); SleepTimer.set(this@PlayerActivity, minutes); sleepAdd(0) }
        }
        overlay.removeAllViews()
        overlay.addView(box, FrameLayout.LayoutParams(dp(560), WRAP_CONTENT, Gravity.CENTER))
        overlay.visibility = View.VISIBLE; optionsOpen = true
        box.requestFocus()
    }

    private fun showEntries(title: String, subtitle: String?, entries: List<MenuEntry>) {
        overlay.removeAllViews()
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = Design.glass(this@PlayerActivity, Design.R_LG, solid = true); setPadding(dp(28), dp(Sp.XL), dp(28), dp(22))
            clipChildren = false; clipToPadding = false
        }
        panel.addView(label(Typo.TITLE, Design.TEXT, 600).apply { text = title })
        subtitle?.let { panel.addView(label(Typo.SMALL, Design.TEXT2, 400).apply { text = it }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(2) }) }
        var first: View? = null
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false; clipToPadding = false }
        for (e in entries) {
            val tint = if (e.danger) Design.ERROR else Design.TEXT
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18), 0, dp(18), 0); background = Design.glass(this@PlayerActivity, Design.R_CTRL)
                if (e.icon != 0) addView(icon(e.icon, 22, tint), LinearLayout.LayoutParams(dp(22), dp(22)).apply { marginEnd = dp(14) })
                addView(label(Typo.LABEL, tint, 500).apply { text = e.label }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                e.detail?.let { addView(label(Typo.SMALL, Design.TEXT2, 400, mono = true).apply { text = it }) }
                Design.focusable(this, Design.R_CTRL, Design.SCALE_ROW)
                setOnClickListener { closeOptions(); e.onClick() }
            }
            rows.addView(row, LinearLayout.LayoutParams(MATCH_PARENT, dp(50)).apply { topMargin = dp(Sp.S) })
            if (first == null) first = row
        }
        panel.addView(android.widget.ScrollView(this).apply { isVerticalScrollBarEnabled = false; clipChildren = false; clipToPadding = false; addView(rows) }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        overlay.addView(panel, FrameLayout.LayoutParams(dp(460), WRAP_CONTENT, Gravity.CENTER).apply { topMargin = dp(20); bottomMargin = dp(20) })
        overlay.visibility = View.VISIBLE; optionsOpen = true
        first?.requestFocus()
    }

    // ---------------------------------------------------------------- průvodce přes obraz

    private fun showGuide() {
        val q = Playback.queue
        if (q.isEmpty()) return
        bar.hide()
        guideAdapter.submit(q)
        guide.visibility = View.VISIBLE; guideOpen = true
        val idx = Playback.queueIndex.coerceIn(0, q.size - 1)
        (guideList.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(idx, (resources.displayMetrics.heightPixels * 0.4f).toInt() - dp(36))
        focusGuide(idx, 8)
    }

    private fun focusGuide(idx: Int, tries: Int) {
        guideList.post {
            val v = guideList.findViewHolderForAdapterPosition(idx)?.itemView
            if (v != null && v.height > 0) v.requestFocus() else if (tries > 0) focusGuide(idx, tries - 1)
        }
    }

    private fun bindSched(li: LiveItem) {
        val box = guideSched
        box.removeAllViews()
        box.addView(label(Typo.HEADING, Design.TEXT, 600, lines = 2).apply { text = li.ch.name })
        val epg = Library.epgOf(li)
        val t = System.currentTimeMillis()
        val sched = epg?.schedule(li.ch).orEmpty()
        val from = sched.firstOrNull { it.isNow(t) }?.start ?: t
        val list = sched.filter { it.start >= from }.take(7)
        if (list.isEmpty()) {
            box.addView(label(Typo.BODY, Design.MUTED, 400, lines = 3).apply { text = "Program není k dispozici." }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(Sp.L) })
            return
        }
        list.forEach { p ->
            val now = p.isNow(t)
            val r = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
            r.addView(label(Typo.SMALL, if (now) Design.accent else Design.MUTED, 500, mono = true).apply { text = hhmm(p.start) }, LinearLayout.LayoutParams(dp(64), WRAP_CONTENT))
            r.addView(label(Typo.LABEL, if (now) Design.TEXT else Design.TEXT2, if (now) 600 else 400).apply { text = p.title }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            box.addView(r, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(Sp.M) })
        }
    }

    private fun closeGuide() { guide.visibility = View.GONE; guideOpen = false; window.decorView.requestFocus() }

    /** Řádek průvodce: číslo, název, co právě běží a průběh. OK přepne na kanál. */
    private inner class GuideRow(c: android.content.Context) : ListRow(c, heightDp = 68) {
        private val number = c.label(Typo.SMALL, Design.MUTED, 500, mono = true).apply { gravity = Gravity.END }
        private var item: LiveItem? = null
        init {
            lead(number, 52)
            setOnFocusChangeListenerSafe { f -> if (f) item?.let { bindSched(it) } }
            setOnClickListener {
                val li = item ?: return@setOnClickListener
                val i = Playback.queue.indexOfFirst { it.key == li.key }
                closeGuide()
                if (i >= 0) Playback.zapTo(i)
            }
        }
        fun bind(i: LiveItem) {
            item = i
            number.text = if (i.ch.number > 0) i.ch.number.toString() else ""
            val store = Library.epgOf(i)
            store?.ensureNow(i.ch)
            val now = store?.now(i.ch)
            val cur = i.key == Playback.item?.liveItem?.key
            titleView.setTextColor(if (cur) Design.accent else Design.TEXT)
            setContent(i.ch.name, now?.let { "${hhmm(it.start)}  ${it.title}" }, null, now?.let { it.progress() / 1000f },
                listOfNotNull(i.ch.number.takeIf { it > 0 }?.let { "kanál $it" }, i.ch.name, now?.title, if (cur) "právě hraje" else null).joinToString(", "))
        }
    }

    private fun closeOptions() { overlay.visibility = View.GONE; overlay.removeAllViews(); optionsOpen = false; window.decorView.requestFocus() }

    // ---------------------------------------------------------------- info lišta (televize, filmy)

    private inner class InfoBar {
        private val logo = LogoTile(this@PlayerActivity, 18f)
        private val channel = label(Typo.LABEL, Design.TEXT2, 500)
        private val title = label(Typo.HEADLINE, Design.TEXT, 600)
        private val time = label(Typo.BODY, Design.TEXT2, 400, mono = true)
        private val progress = progressBar(4)
        private val next = label(Typo.BODY, Design.MUTED, 400)
        private val clock = label(Typo.TITLE, Design.TEXT, 500, mono = true)
        private val statusText = label(Typo.BODY, Design.TEXT2, 500, lines = 4).apply { polite() }
        var visible = false; private set
        private val hideRun = Runnable { hide() }

        val view = LinearLayout(this@PlayerActivity).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.BOTTOM
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.TRANSPARENT, Design.withAlpha(Color.BLACK, 0.72f), Design.withAlpha(Color.BLACK, 0.94f)))
            setPadding(dp(Sp.XXXL), dp(130), dp(Sp.XXXL), dp(Sp.XXL)); alpha = 0f
            addView(logo, LinearLayout.LayoutParams(dp(132), dp(78)).apply { bottomMargin = dp(Sp.XS) })
            val col = LinearLayout(this@PlayerActivity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(Sp.XL), 0, dp(Sp.XL), 0) }
            col.addView(channel)
            col.addView(title, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(Sp.S) })
            val tl = LinearLayout(this@PlayerActivity).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            tl.addView(time)
            tl.addView(progress, LinearLayout.LayoutParams(dp(300), dp(Sp.XS)).apply { marginStart = dp(Sp.L) })
            col.addView(tl, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(Sp.M) })
            col.addView(next, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            col.addView(statusText, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(10) })
            addView(col, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(clock)
        }

        init {
            // nápověda ovládání vpravo nad hodinami (ikony tlačítek ovladače)
            val live = Playback.item?.live != false
            val hints = if (live) listOf("▲▼" to "kanál", "◀" to "průvodce", "OK" to "možnosti") else listOf("◀▶" to "±10 s", "OK" to "možnosti")
            (view.getChildAt(1) as? LinearLayout)?.addView(hintBar(*hints.toTypedArray()), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = dp(Sp.M) })
        }

        fun bind() {
            val it = Playback.pending ?: Playback.item ?: return
            logo.bind(it.title, it.logo, Library.client(it.src), 200)
            val q = Playback.queue
            channel.text = if (it.live) listOfNotNull(it.liveItem?.ch?.number?.takeIf { n -> n > 0 }?.toString(), it.title).joinToString("   ") + (if (q.size > 1) "      ${Playback.queueIndex + 1} / ${q.size}" else "")
            else it.subtitle ?: it.src.name
            tick()
            if (!it.live) { title.text = it.title; next.visibility = View.GONE; return }
            val li = it.liveItem
            val e = li?.let { x -> Library.epgOf(x) }
            val t = System.currentTimeMillis()
            val sched = li?.let { x -> e?.schedule(x.ch) }
            val now = sched?.firstOrNull { p -> p.isNow(t) } ?: li?.let { x -> e?.now(x.ch) }
            val nx = sched.orEmpty().firstOrNull { p -> p.start >= (now?.stop ?: t) - 1000 }
            // Bez programu by se název kanálu zopakoval dvakrát: nahoře pak číslo a zdroj, velký titul je kanál.
            val num = it.liveItem?.ch?.number?.takeIf { n -> n > 0 }?.toString()
            val idx = if (q.size > 1) "      ${Playback.queueIndex + 1} / ${q.size}" else ""
            channel.text = listOfNotNull(num, if (now != null) it.title else it.src.name).joinToString("   ") + idx
            title.text = now?.title ?: it.title
            time.text = now?.let { p -> "${hhmm(p.start)} – ${hhmm(p.stop)}   ·   ${remaining(p, t)}" } ?: "Bez programu"
            progress.visibility = if (now == null) View.GONE else View.VISIBLE
            progress.progress = now?.progress(t) ?: 0
            next.text = nx?.let { p -> "Dále   ${hhmm(p.start)}   ${p.title}" } ?: ""
            next.visibility = if (nx == null) View.GONE else View.VISIBLE
        }

        /** Hodiny a u filmů pozice. */
        fun tick() {
            clock.text = hhmm(System.currentTimeMillis())
            val it = Playback.item ?: return
            if (!it.live) {
                val p = Playback.player
                val d = p.duration.takeIf { x -> x > 0 }
                time.text = if (d != null) "${mmss(p.currentPosition)} / ${mmss(d)}" else mmss(p.currentPosition)
                progress.visibility = if (d != null) View.VISIBLE else View.GONE
                progress.progress = if (d != null) (p.currentPosition * 1000 / d).toInt() else 0
            }
        }

        fun status(msg: String?, error: Boolean = false) {
            statusText.text = msg ?: ""
            statusText.setTextColor(if (error) Design.ERROR else Design.TEXT2)
            statusText.visibility = if (msg == null) View.GONE else View.VISIBLE
            if (msg == null && visible) { view.removeCallbacks(hideRun); view.postDelayed(hideRun, HIDE_MS) }
        }

        fun show(keep: Boolean = false) {
            if (Playback.mode == Playback.Mode.AUDIO) return
            visible = true
            view.animate().cancel(); view.animate().alpha(1f).setDuration(if (Design.reducedMotion) 0 else 150).start()
            view.removeCallbacks(hideRun)
            if (!keep) view.postDelayed(hideRun, HIDE_MS)
        }

        fun hide() { visible = false; view.animate().alpha(0f).setDuration(if (Design.reducedMotion) 0 else 250).start() }
    }

    private fun remaining(p: Program, now: Long): String { val m = ((p.stop - now) / 60_000).coerceAtLeast(0); return if (m >= 60) "zbývá ${m / 60} h ${m % 60} min" else "zbývá $m min" }

    companion object { private const val HIDE_MS = 5000L; const val EXTRA_FROM_PREVIEW = "fromPreview" }
}
