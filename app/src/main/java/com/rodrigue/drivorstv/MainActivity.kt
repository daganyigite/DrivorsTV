package com.rodrigue.drivorstv

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.view.animation.DecelerateInterpolator
import android.view.animation.LinearInterpolator
import java.util.Locale
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.graphics.drawable.AdaptiveIconDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.FocusFinder
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextClock
import android.widget.TextView
import android.widget.Toast

/**
 * Drivors TV : écran d'accueil pour la télé.
 * Tout l'écran est construit dans le code (pas de fichiers de mise en page),
 * pour qu'on puisse l'améliorer facilement au fur et à mesure.
 */
class MainActivity : Activity() {

    data class App(
        val label: String,
        val pkg: String,
        val icon: Drawable,
        val banner: Drawable?,
        val launch: Intent,
        val installed: Long = 0L
    )

    // Couleurs de la maquette
    private val bg = Color.parseColor("#0B0E14")
    private val pill = Color.parseColor("#1F2638")
    private val panel = Color.parseColor("#161B23")
    private val fg = Color.parseColor("#F2F4F7")
    private val muted = Color.parseColor("#C9D0DB")
    private val accent = Color.parseColor("#6EA8FE")

    // Police des titres et des boutons : Outfit (libre, SIL OFL), le reste en Roboto
    private val titleFont by lazy { outfit(700) }
    private val labelFont by lazy { outfit(600) }
    private val softFont by lazy { outfit(500) }

    private fun outfit(weight: Int): Typeface = try {
        if (Build.VERSION.SDK_INT >= 26)
            Typeface.Builder(assets, "fonts/outfit.ttf").setFontVariationSettings("'wght' $weight").build()
        else Typeface.DEFAULT_BOLD
    } catch (_: Exception) { Typeface.DEFAULT_BOLD }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var prefs: SharedPreferences
    private var apps: List<App> = emptyList()
    private var shows: List<Show> = emptyList()
    private var showsLoadedAt = 0L
    private var featured: List<Show> = emptyList()
    private var featuredIndex = 0
    private var news: List<News> = emptyList()
    private var newsLoadedAt = 0L
    private var newsFilter: String? = null
    private var pendingUpdate: Updater.Release? = null

    private lateinit var scroll: ScrollView
    private lateinit var column: LinearLayout
    private lateinit var topBar: View
    private lateinit var heroBox: FrameLayout
    // Grande bannière : deux images l'une sur l'autre, la nouvelle apparaît en fondu sur l'ancienne
    private lateinit var heroA: ImageView
    private lateinit var heroB: ImageView
    private var heroFront = 0
    private var heroToken = 0
    private lateinit var ambient: View
    private var ambientColor = 0
    private lateinit var heroText: LinearLayout
    private lateinit var heroLogo: ImageView
    private lateinit var heroInfo: LinearLayout
    private lateinit var heroTrailer: TextView
    private lateinit var heroMore: TextView
    private var dotFill: View? = null
    private var resumed = false
    private var showsTriedAt = 0L
    private lateinit var bgDim: View
    private lateinit var homeRows: LinearLayout
    private lateinit var appsPage: LinearLayout
    private lateinit var appsGrid: GridLayout
    private lateinit var newsPage: LinearLayout
    private lateinit var newsChips: LinearLayout
    private lateinit var newsList: GridLayout
    private lateinit var selectionRow: LinearLayout
    private lateinit var filmsRow: LinearLayout
    private lateinit var seriesRow: LinearLayout
    private lateinit var filmsTitle: TextView
    private lateinit var seriesTitle: TextView
    private lateinit var crunchyRow: LinearLayout
    private lateinit var crunchyTitle: LinearLayout
    private var crunchy: List<Show> = emptyList()
    private lateinit var youtubeRow: LinearLayout
    private lateinit var youtubeTitle: LinearLayout
    private var videos: List<Video> = emptyList()
    private var videosLoadedAt = 0L
    private lateinit var myAppsRow: LinearLayout
    private lateinit var heroSource: TextView
    private lateinit var heroTitle: TextView
    private lateinit var heroLine: TextView
    private lateinit var heroOpen: TextView
    private lateinit var dots: LinearLayout
    private lateinit var quickPanel: LinearLayout
    private lateinit var updateItem: TextView
    private lateinit var homeItem: TextView
    private lateinit var updatePill: TextView
    private lateinit var canalTab: TextView
    private lateinit var detail: FrameLayout
    private val tabs = mutableListOf<TextView>()
    private var currentTab = TAB_HOME

    /** Passe au titre suivant ; showFeatured() reprogramme le prochain passage. */
    private val rotate = Runnable {
        if (featured.size > 1) {
            featuredIndex = (featuredIndex + 1) % featured.size
            showFeatured()
        }
    }

    // ---------------------------------------------------------------- cycle de vie

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("drivors", MODE_PRIVATE)
        Images.init(this)
        setContentView(buildScreen())
        fullScreen()

        // Défilement « par rangée » (comme MusiqueTV) : la rangée choisie se cale sous la barre
        window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> now?.let { snapScroll(it) } }

        // Les rangées d'applis ne sont reconstruites que si une appli est installée ou supprimée
        val f = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        registerReceiver(packageWatcher, f)

        // Affichage instantané : dernière copie enregistrée sur la télé
        restoreCache()
        checkUpdate(manual = false)
        handler.postDelayed(newsTimer, NEWS_EVERY)
    }

    override fun onDestroy() {
        super.onDestroy()
        try { unregisterReceiver(packageWatcher) } catch (_: Exception) {}
        handler.removeCallbacksAndMessages(null)
    }

    private var appsDirty = true
    private val packageWatcher = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context, i: Intent) {
            appsDirty = true
            if (hasWindowFocus()) { appsDirty = false; refreshApps() }
        }
    }

    /** Actualités rafraîchies toutes les 20 minutes, sans casser la sélection en cours. */
    private val newsTimer = object : Runnable {
        override fun run() {
            Thread {
                val list = try { Content.loadNews() } catch (_: Exception) { emptyList() }
                runOnUiThread {
                    if (list.isNotEmpty()) {
                        news = list; newsLoadedAt = System.currentTimeMillis(); saveNews()
                        if (currentTab == TAB_NEWS && newsList.findFocus() == null) showNews()
                    }
                }
            }.start()
            handler.postDelayed(this, NEWS_EVERY)
        }
    }

    // ---------------------------------------------------------------- copie locale (démarrage instantané)

    private fun restoreCache() {
        try {
            val f = java.io.File(filesDir, "shows.json")
            if (f.exists()) {
                val cf = java.io.File(filesDir, "crunchy.json")
                if (cf.exists()) crunchy = Content.showsFromJson(cf.readText())
                val l = Content.showsFromJson(f.readText())
                if (l.isNotEmpty()) {
                    shows = l; featured = l.take(6); featuredIndex = 0
                    showsLoadedAt = prefs.getLong("shows_at", 0L)
                    showFeatured() // les rangées sont remplies quand la liste des applis est prête (refreshApps)
                }
            }
            val y = java.io.File(filesDir, "youtube.json")
            if (y.exists()) {
                videos = Content.videosFromJson(y.readText())
                videosLoadedAt = prefs.getLong("videos_at", 0L)
            }
            val n = java.io.File(filesDir, "news.json")
            if (n.exists()) {
                news = Content.newsFromJson(n.readText())
                newsLoadedAt = prefs.getLong("news_at", 0L)
            }
        } catch (_: Exception) {}
    }

    private fun saveShows() {
        try {
            java.io.File(filesDir, "shows.json").writeText(Content.showsToJson(shows))
            java.io.File(filesDir, "crunchy.json").writeText(Content.showsToJson(crunchy))
            prefs.edit().putLong("shows_at", showsLoadedAt).apply()
        } catch (_: Exception) {}
    }

    private fun saveNews() {
        try {
            java.io.File(filesDir, "news.json").writeText(Content.newsToJson(news))
            prefs.edit().putLong("news_at", newsLoadedAt).apply()
        } catch (_: Exception) {}
    }

    // ---------------------------------------------------------------- défilement par rangée

    private fun isIn(v: View, ancestor: View): Boolean {
        var p: Any? = v
        while (p is View) { if (p === ancestor) return true; p = p.parent }
        return false
    }

    private fun topIn(v: View, ancestor: View): Int {
        var y = 0
        var c: View = v
        while (c !== ancestor) { y += c.top; c = c.parent as? View ?: break }
        return y
    }

    private fun snapScroll(v: View) {
        if (isIn(v, topBar)) { scroll.smoothScrollTo(0, 0); return }
        if (!isIn(v, column)) return
        if (isIn(v, heroBox) || isIn(v, newsChips) || isIn(v, sortChips)) { scroll.smoothScrollTo(0, 0); return }
        val container: ViewGroup = listOf<ViewGroup>(homeRows, newsList, appsGrid).firstOrNull { isIn(v, it) } ?: return
        var c: View = v
        while (c.parent !== container) c = c.parent as? View ?: return
        // Dans l'accueil, on cale le titre de la rangée (juste au-dessus)
        var anchor = c
        if (container === homeRows) {
            val i = homeRows.indexOfChild(c)
            if (i > 0) anchor = homeRows.getChildAt(i - 1)
        }
        val first = container.getChildAt(0) ?: return
        val top = topIn(anchor, column)
        val target = if (top <= topIn(first, column) + dp(4)) 0 else top - dp(78)
        scroll.smoothScrollTo(0, maxOf(0, target))
    }

    /** Toute la surface de l'écran, sans barre système. */
    @Suppress("DEPRECATION")
    private fun fullScreen() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) fullScreen()
    }

    override fun onResume() {
        super.onResume()
        if (appsDirty) { appsDirty = false; refreshApps() }
        if (this::homeItem.isInitialized) refreshHomeRow()
        // (rangée Crunchyroll vide = chargement aussi, même si le reste est récent)
        // (au plus une tentative toutes les 10 minutes, pour ne pas tout recharger à chaque retour)
        val now = System.currentTimeMillis()
        if ((now - showsLoadedAt > 3 * 3600_000L || crunchy.isEmpty()) && now - showsTriedAt > 10 * 60_000L) {
            showsTriedAt = now; loadShows()
        }
        if (System.currentTimeMillis() - videosLoadedAt > 3600_000L) loadVideos()
        // Recherche de mise à jour une fois par jour (pas seulement au démarrage)
        if (System.currentTimeMillis() - prefs.getLong("update_at", 0L) > 12 * 3600_000L) checkUpdate(manual = false)
        resumed = true
        scheduleRotate()
    }

    override fun onPause() {
        super.onPause()
        resumed = false
        handler.removeCallbacks(rotate)
    }

    /** Appui sur le bouton Accueil alors qu'on est déjà dans le lanceur. */
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        hideQuickPanel()
        detail.visibility = View.GONE
        selectTab(TAB_HOME)
        scroll.scrollTo(0, 0)
        tabs[TAB_HOME].requestFocus()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // Un écran d'accueil ne se ferme pas avec Retour.
        when {
            detail.visibility == View.VISIBLE -> closeDetail()
            quickPanel.visibility == View.VISIBLE -> hideQuickPanel()
            currentTab != TAB_HOME -> { selectTab(TAB_HOME); tabs[TAB_HOME].requestFocus() }
            else -> scroll.smoothScrollTo(0, 0)
        }
    }

    // ---------------------------------------------------------------- construction de l'écran

    private fun buildScreen(): View {
        val root = FrameLayout(this).apply { setBackgroundColor(bg) }
        root.addView(buildBackdrop(), FrameLayout.LayoutParams(MATCH, MATCH))

        // Le défilement automatique d'Android est coupé : c'est snapScroll() qui décide
        scroll = object : ScrollView(this) {
            override fun computeScrollDeltaToGetChildRectOnScreen(rect: android.graphics.Rect?): Int = 0
        }.apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            isFocusable = false
            clipChildren = false
        }
        column = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        scroll.addView(column)

        heroBox = buildHero()
        column.addView(heroBox, LinearLayout.LayoutParams(MATCH, dp(344)))

        homeRows = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(48), 0, dp(48), dp(200))
            clipChildren = false
            clipToPadding = false
        }
        selectionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        myAppsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        filmsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        seriesRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        filmsTitle = rowTitle("Films du moment").apply { setPadding(0, dp(14), 0, dp(8)); visibility = View.GONE }
        seriesTitle = rowTitle("Séries du moment").apply { setPadding(0, dp(14), 0, dp(8)); visibility = View.GONE }
        youtubeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        youtubeTitle = channelTitle("YouTube", YOUTUBE).apply { visibility = View.GONE }
        crunchyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        crunchyTitle = channelTitle("Crunchyroll", CRUNCHYROLL).apply { visibility = View.GONE }
        // Ordre : Mes applis, puis les chaînes d'applis (Crunchyroll), puis la sélection
        homeRows.addView(rowTitle("Mes applis"))
        homeRows.addView(hScroll(myAppsRow))
        homeRows.addView(youtubeTitle)
        homeRows.addView(hScroll(youtubeRow))
        homeRows.addView(crunchyTitle)
        homeRows.addView(hScroll(crunchyRow))
        homeRows.addView(rowTitle("Sélection pour toi").apply { setPadding(0, dp(14), 0, dp(8)) })
        homeRows.addView(hScroll(selectionRow))
        homeRows.addView(filmsTitle)
        homeRows.addView(hScroll(filmsRow))
        homeRows.addView(seriesTitle)
        homeRows.addView(hScroll(seriesRow))
        column.addView(homeRows)

        newsPage = buildNewsPage()
        column.addView(newsPage)

        appsPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(48), dp(84), dp(48), dp(200))
            clipChildren = false; clipToPadding = false
            visibility = View.GONE
        }
        appsPage.addView(rowTitle("Toutes les applis"))
        appsPage.addView(hScroll(buildSortChips()))
        appsGrid = GridLayout(this).apply { columnCount = 7; clipChildren = false; clipToPadding = false }
        appsPage.addView(appsGrid)
        column.addView(appsPage)

        root.addView(scroll, FrameLayout.LayoutParams(MATCH, MATCH))

        // Voile sous la barre : le contenu qui remonte s'efface au lieu de passer dans la barre
        val scrim = View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0xF20B0E14.toInt(), 0xB30B0E14.toInt(), 0x000B0E14)
            )
            alpha = 0f
        }
        root.addView(scrim, FrameLayout.LayoutParams(MATCH, dp(118)))
        scroll.setOnScrollChangeListener { _, _, y, _, _ ->
            scrim.alpha = (y / dp(60).toFloat()).coerceIn(0f, 1f)
            updateDim()
        }

        topBar = buildTopBar()
        root.addView(topBar, FrameLayout.LayoutParams(MATCH, WRAP))

        quickPanel = buildQuickPanel()
        root.addView(quickPanel, FrameLayout.LayoutParams(dp(330), MATCH, Gravity.END))

        // La sélection ne sort jamais de la fiche ouverte (seul Retour la ferme)
        detail = object : FrameLayout(this) {
            override fun focusSearch(focused: View?, direction: Int): View? =
                FocusFinder.getInstance().findNextFocus(this, focused, direction) ?: focused
        }.apply {
            setBackgroundColor(Color.argb(235, 11, 14, 20))
            visibility = View.GONE
            isClickable = true
        }
        root.addView(detail, FrameLayout.LayoutParams(MATCH, MATCH))
        return root
    }

    private fun buildTopBar(): View {
        // ◀ ▶ au bout de la barre : on reste dans la barre, sans descendre sur les applis
        val bar = object : LinearLayout(this) {
            override fun focusSearch(focused: View?, direction: Int): View? {
                if (direction != View.FOCUS_LEFT && direction != View.FOCUS_RIGHT) return super.focusSearch(focused, direction)
                return FocusFinder.getInstance().findNextFocus(this, focused, direction) ?: focused
            }
        }.apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(48), dp(18), dp(48), 0)
        }

        // Pilule : Rechercher, Accueil, Canal+, News, Applis
        val nav = pillBox()
        nav.addView(iconButton(R.drawable.ic_search, "Rechercher") { openSearch() })
        listOf("Accueil", canalLabel(), "News", "Applis").forEachIndexed { i, label ->
            val t = tabView(label, i)
            tabs.add(t)
            nav.addView(t)
        }
        canalTab = tabs[TAB_CANAL]
        canalTab.setOnLongClickListener { chooseCanalApp(); true }
        bar.addView(nav, wrapParams(end = 10))

        // Pilule : 3 icônes rapides
        val quick = pillBox()
        quick.addView(iconButton(R.drawable.ic_sparkle, "Assistant") { openAssistant() })
        quick.addView(iconButton(R.drawable.ic_gear, "Paramètres") { openSettings(Settings.ACTION_SETTINGS) })
        bar.addView(quick, wrapParams(end = 10))

        // Rond seul : Réglages rapides
        bar.addView(iconButton(R.drawable.ic_sliders, "Réglages rapides", size = 39, filled = true) {
            showQuickPanel()
        })

        bar.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))

        // Pastille visible seulement quand une nouvelle version existe
        updatePill = TextView(this).apply {
            text = "Mise à jour"
            setTextColor(bg)
            textSize = 14f
            typeface = labelFont
            setPadding(dp(14), dp(7), dp(14), dp(7))
            background = rounded(accent, 99)
            isFocusable = true
            visibility = View.GONE
            setOnClickListener { startUpdate() }
            focusEffect(this, ring = true)
        }
        bar.addView(updatePill, wrapParams(end = 14))

        // Pilule d'état (non sélectionnable) : réseau, heure, Drivors TV
        val status = pillBox().apply { setPadding(dp(14), dp(9), dp(16), dp(9)) }
        netIcon = ImageView(this).apply { setImageResource(R.drawable.ms_wifi); setColorFilter(fg) }
        status.addView(netIcon, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginEnd = dp(10) })
        status.addView(TextClock(this).apply {
            format24Hour = "HH:mm"
            format12Hour = "HH:mm"
            setTextColor(fg)
            textSize = 15f
            typeface = labelFont
        }, wrapParams(end = 12))
        status.addView(TextView(this).apply {
            text = getString(R.string.app_name)
            setTextColor(muted)
            textSize = 15f
            typeface = softFont
        })
        bar.addView(status)
        watchNetwork()

        selectTab(TAB_HOME)
        return bar
    }

    // ---------------------------------------------------------------- état du réseau (barre du haut)

    private lateinit var netIcon: ImageView
    private var netState = ""

    /** Icône Wi-Fi / câble / hors ligne, mise à jour dès que la connexion change. */
    private fun watchNetwork() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        fun update() {
            val caps = try { cm.getNetworkCapabilities(cm.activeNetwork) } catch (_: Exception) { null }
            val state = when {
                caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) -> "none"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
                else -> "wifi"
            }
            runOnUiThread { showNetwork(state) }
        }
        update()
        if (Build.VERSION.SDK_INT >= 24) try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) = update()
                override fun onLost(network: Network) = update()
                override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) = update()
            })
        } catch (_: Exception) {}
    }

    private fun showNetwork(state: String) {
        if (state == netState) return
        netState = state
        when (state) {
            "ethernet" -> { netIcon.setImageResource(R.drawable.ms_settings_ethernet); netIcon.setColorFilter(fg) }
            "wifi" -> { netIcon.setImageResource(R.drawable.ms_wifi); netIcon.setColorFilter(fg) }
            else -> { netIcon.setImageResource(R.drawable.ms_wifi_off); netIcon.setColorFilter(Color.parseColor("#FF8A80")) }
        }
        netIcon.contentDescription = netLabel()
    }

    private fun netLabel() = when (netState) {
        "ethernet" -> "Câble"
        "wifi" -> "Connecté"
        else -> "Hors ligne"
    }

    /** Image du film / de la série sur TOUT l'écran, derrière le reste. */
    private fun buildBackdrop(): FrameLayout {
        val layer = FrameLayout(this).apply { background = HeroArt(accent); clipChildren = true }
        heroA = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        heroB = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; alpha = 0f }
        layer.addView(heroA, FrameLayout.LayoutParams(MATCH, MATCH))
        layer.addView(heroB, FrameLayout.LayoutParams(MATCH, MATCH))
        // voile à gauche (texte lisible) et en bas (rangées lisibles)
        layer.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xD90B0E14.toInt(), 0x800B0E14.toInt(), 0x000B0E14)
            )
        }, FrameLayout.LayoutParams(dp(600), MATCH))
        layer.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x000B0E14, 0x990B0E14.toInt(), 0xF20B0E14.toInt())
            )
        }, FrameLayout.LayoutParams(MATCH, MATCH).apply { topMargin = dp(230) })
        // voile en haut : l'heure et la barre restent lisibles sur une image très claire
        layer.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(0x990B0E14.toInt(), 0x000B0E14)
            )
        }, FrameLayout.LayoutParams(MATCH, dp(110)))
        // lueur aux couleurs du film affiché, sous les rangées
        ambient = View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0))
        }
        layer.addView(ambient, FrameLayout.LayoutParams(MATCH, MATCH).apply { topMargin = dp(200) })
        // assombrit le fond quand on descend dans les rangées ou qu'on change d'onglet
        bgDim = View(this).apply { setBackgroundColor(bg); alpha = 0f }
        layer.addView(bgDim, FrameLayout.LayoutParams(MATCH, MATCH))
        return layer
    }

    private fun updateDim() {
        if (!this::bgDim.isInitialized) return
        val target = if (currentTab != TAB_HOME) 0.94f
            else (scroll.scrollY / dp(260).toFloat()).coerceIn(0f, 0.8f)
        bgDim.alpha = target
    }

    private fun buildHero(): FrameLayout {
        val box = FrameLayout(this).apply { clipChildren = false; clipToPadding = false }

        heroText = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipToPadding = false
            clipChildren = false
            setPadding(dp(48), dp(72), 0, 0)
        }
        // Pastille de la plateforme, à ses couleurs (rouge Netflix, bleu Prime Video…)
        heroSource = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 11f; typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.1f
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        // Logo officiel du film ; le titre écrit ne sert que s'il n'y a pas de logo
        heroLogo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_START
            adjustViewBounds = true
            maxHeight = dp(72)
            maxWidth = dp(400)
            visibility = View.GONE
        }
        heroTitle = TextView(this).apply {
            setTextColor(fg); textSize = 40f; typeface = titleFont
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setShadowLayer(dp(8).toFloat(), 0f, dp(2).toFloat(), 0x99000000.toInt())
        }
        heroInfo = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        heroLine = TextView(this).apply {
            setTextColor(Color.parseColor("#E3E7ED")); textSize = 15f
            setLineSpacing(0f, 1.15f)
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        heroOpen = heroButton("Regarder", R.drawable.ms_play_arrow, primary = true) { featured.getOrNull(featuredIndex)?.let { watchOrDetail(it) } }
        heroTrailer = heroButton("Bande-annonce", R.drawable.ms_movie) { featured.getOrNull(featuredIndex)?.trailer?.let { openTrailer(it) } }
        heroMore = heroButton("Infos", R.drawable.ms_info) { featured.getOrNull(featuredIndex)?.let { openShow(it) } }
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            clipChildren = false; clipToPadding = false
        }
        buttons.addView(heroOpen, wrapParams(end = 12))
        buttons.addView(heroTrailer, wrapParams(end = 12))
        buttons.addView(heroMore)

        heroText.addView(heroSource, wrapParams())
        heroText.addView(heroLogo, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(10) })
        heroText.addView(heroTitle, LinearLayout.LayoutParams(dp(560), WRAP).apply { topMargin = dp(6) })
        heroText.addView(heroInfo, wrapParams().apply { topMargin = dp(10) })
        heroText.addView(heroLine, LinearLayout.LayoutParams(dp(520), WRAP).apply { topMargin = dp(8) })
        heroText.addView(buttons, wrapParams().apply { topMargin = dp(18) })
        box.addView(heroText, FrameLayout.LayoutParams(MATCH, MATCH))

        dots = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        box.addView(dots, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.BOTTOM).apply {
            marginEnd = dp(48); bottomMargin = dp(18)
        })
        return box
    }

    private fun buildNewsPage(): LinearLayout {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(48), dp(80), dp(48), dp(200))
            clipChildren = false; clipToPadding = false
            visibility = View.GONE
        }
        page.addView(TextView(this).apply {
            text = "Actualités du moment"
            setTextColor(fg); textSize = 26f; typeface = titleFont
            setPadding(0, 0, 0, dp(10))
        })
        newsChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val names = listOf<String?>(null) + Content.feeds.map { it.first }
        for (n in names) {
            newsChips.addView(TextView(this).apply {
                text = n ?: "Tout"
                tag = n
                textSize = 14f
                typeface = labelFont
                setPadding(dp(16), dp(7), dp(16), dp(7))
                isFocusable = true
                setOnClickListener { newsFilter = n; styleChips(); showNews() }
                setOnFocusChangeListener { _, _ -> styleChips() }
            }, wrapParams(end = 8))
        }
        page.addView(hScroll(newsChips))
        newsList = GridLayout(this).apply {
            columnCount = 3
            setPadding(0, dp(16), 0, 0)
            clipChildren = false; clipToPadding = false
        }
        page.addView(newsList, LinearLayout.LayoutParams(MATCH, WRAP))
        styleChips()
        return page
    }

    private fun buildQuickPanel(): LinearLayout {
        // Tout en bas (ou en haut) de la liste, la sélection reste dans le panneau au lieu de sauter sur la page
        val p = object : LinearLayout(this) {
            override fun focusSearch(focused: View?, direction: Int): View? =
                FocusFinder.getInstance().findNextFocus(this, focused, direction) ?: focused
        }.apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(0xF5161B23.toInt(), 0xFA161B23.toInt()))
            setPadding(dp(20), dp(24), dp(20), dp(18))
            visibility = View.GONE
            elevation = dp(12).toFloat()
        }
        p.addView(TextView(this).apply {
            text = "Réglages rapides"
            setTextColor(fg); textSize = 21f; typeface = titleFont
            setPadding(dp(8), 0, 0, dp(6))
        })
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list.addView(panelGroup("Télé"))
        val items = listOf(
            Triple("Wi-Fi", R.drawable.ms_wifi, Settings.ACTION_WIFI_SETTINGS),
            Triple("Bluetooth", R.drawable.ms_bluetooth, Settings.ACTION_BLUETOOTH_SETTINGS),
            Triple("Son", R.drawable.ms_volume_up, Settings.ACTION_SOUND_SETTINGS),
            Triple("Image et écran", R.drawable.ms_tv, Settings.ACTION_DISPLAY_SETTINGS),
            Triple("Mise en veille", R.drawable.ms_bedtime, Settings.ACTION_DREAM_SETTINGS),
            Triple("Date et heure", R.drawable.ms_schedule, Settings.ACTION_DATE_SETTINGS),
            Triple("Applications", R.drawable.ms_apps, Settings.ACTION_APPLICATION_SETTINGS),
            Triple("Tous les paramètres", R.drawable.ms_settings, Settings.ACTION_SETTINGS)
        )
        for ((label, icon, action) in items) {
            val r = panelItem(icon, label) { hideQuickPanel(); openSettings(action) }
            panelStates[label] = r.third
            list.addView(r.first)
        }
        list.addView(panelGroup("Drivors TV"))
        val canal = panelItem(R.drawable.ms_swap_horiz, "Raccourci Canal+") { hideQuickPanel(); chooseCanalApp() }
        panelStates["Canal"] = canal.third
        list.addView(canal.first)
        val home = panelItem(R.drawable.ms_home, "Bouton Accueil") { toggleHomeLock() }
        homeItem = home.third
        homeSwitch = switchView()
        home.first.addView(homeSwitch, LinearLayout.LayoutParams(dp(36), dp(20)).apply { marginStart = dp(8) })
        list.addView(home.first)
        val upd = panelItem(R.drawable.ms_system_update, "Rechercher une mise à jour") {
            if (pendingUpdate != null) startUpdate() else checkUpdate(manual = true)
        }
        updateItem = upd.second
        list.addView(upd.first)
        list.addView(TextView(this).apply {
            text = "Drivors TV v" + Updater.currentName(this@MainActivity) +
                "\nFilms et séries : TMDB · Actualités : RFI, France 24, BBC Afrique, Jeune Afrique, Le Monde"
            setTextColor(muted); textSize = 12f
            setPadding(dp(12), dp(12), 0, 0)
        })
        p.addView(ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(list) },
            LinearLayout.LayoutParams(MATCH, 0, 1f))
        return p
    }

    private val panelStates = HashMap<String, TextView>()
    private lateinit var homeSwitch: FrameLayout

    /** Titre de groupe du panneau (« TÉLÉ », « DRIVORS TV »). */
    private fun panelGroup(t: String) = TextView(this).apply {
        text = t.uppercase()
        setTextColor(muted); textSize = 11f; typeface = labelFont
        letterSpacing = 0.12f
        setPadding(dp(12), dp(14), 0, dp(6))
    }

    /** Ligne du panneau : icône, texte, état à droite. Renvoie (ligne, texte, état). */
    private fun panelItem(icon: Int, label: String, action: () -> Unit): Triple<LinearLayout, TextView, TextView> {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(9), dp(12), dp(9))
            isFocusable = true
            background = rounded(Color.TRANSPARENT, 12)
            setOnClickListener { action() }
        }
        val img = ImageView(this).apply { setImageResource(icon); setColorFilter(fg) }
        val text = TextView(this).apply {
            this.text = label
            setTextColor(fg); textSize = 15f
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        val state = TextView(this).apply { setTextColor(muted); textSize = 13f; maxLines = 1 }
        row.addView(img, LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) })
        row.addView(text, LinearLayout.LayoutParams(0, WRAP, 1f))
        row.addView(state, wrapParams())
        row.setOnFocusChangeListener { _, f ->
            row.background = rounded(if (f) fg else Color.TRANSPARENT, 12)
            img.setColorFilter(if (f) bg else fg)
            text.setTextColor(if (f) bg else fg)
            state.setTextColor(if (f) 0xB30B0E14.toInt() else muted)
        }
        row.layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(2) }
        return Triple(row, text, state)
    }

    /** Petit interrupteur (activé / désactivé). */
    private fun switchView() = FrameLayout(this).apply {
        addView(View(this@MainActivity).apply { background = oval(Color.WHITE, null) },
            FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER_VERTICAL or Gravity.START).apply { marginStart = dp(3); marginEnd = dp(3) })
    }

    private fun setSwitch(s: FrameLayout, on: Boolean) {
        s.background = rounded(if (on) accent else Color.parseColor("#5A6478"), 99)
        val knob = s.getChildAt(0) ?: return
        (knob.layoutParams as FrameLayout.LayoutParams).gravity = Gravity.CENTER_VERTICAL or (if (on) Gravity.END else Gravity.START)
        knob.requestLayout()
    }

    /** Interrupteur du bouton Accueil, et « à autoriser » si l'accessibilité n'est pas encore activée. */
    private fun refreshHomeRow() {
        val on = homeLockOn()
        homeItem.text = if (on && !serviceEnabled()) "à autoriser" else ""
        setSwitch(homeSwitch, on)
    }

    /** États affichés à droite des lignes, relus à chaque ouverture du panneau. */
    private fun refreshPanelStates() {
        panelStates["Wi-Fi"]?.text = netLabel()
        panelStates["Bluetooth"]?.text = try {
            val bt = (getSystemService(BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager)?.adapter
            when { bt == null -> ""; bt.isEnabled -> "Activé"; else -> "Désactivé" }
        } catch (_: Exception) { "" }
        panelStates["Son"]?.text = try {
            val am = getSystemService(AUDIO_SERVICE) as AudioManager
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            "${am.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / max} %"
        } catch (_: Exception) { "" }
        panelStates["Applications"]?.text = apps.size.toString()
        panelStates["Canal"]?.text = canalLabel()
        refreshHomeRow()
    }

    // ---------------------------------------------------------------- données : les applis

    private fun loadApps(): List<App> {
        val pm = packageManager
        val found = LinkedHashMap<String, App>()
        for (cat in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val query = Intent(Intent.ACTION_MAIN).addCategory(cat)
            @Suppress("DEPRECATION")
            val list = pm.queryIntentActivities(query, 0)
            for (ri in list) {
                val ai = ri.activityInfo
                if (ai.packageName == packageName || found.containsKey(ai.packageName)) continue
                val intent = Intent(Intent.ACTION_MAIN)
                    .addCategory(cat)
                    .setClassName(ai.packageName, ai.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
                val banner = ai.loadBanner(pm) ?: ai.applicationInfo.loadBanner(pm)
                @Suppress("DEPRECATION")
                val installed = try { pm.getPackageInfo(ai.packageName, 0).firstInstallTime } catch (_: Exception) { 0L }
                found[ai.packageName] = App(ri.loadLabel(pm).toString(), ai.packageName, ri.loadIcon(pm), banner, intent, installed)
            }
        }
        // Ordre choisi par l'utilisateur, puis les nouvelles applis par ordre alphabétique
        val order = (prefs.getString("app_order", "") ?: "").split(',').filter { it.isNotEmpty() }
        return found.values.sortedBy { it.label.lowercase() }
            .sortedBy { order.indexOf(it.pkg).let { i -> if (i < 0) Int.MAX_VALUE else i } }
    }

    // ---------------------------------------------------------------- déplacer les applis

    private var movingPkg: String? = null
    private var swallowUp = false

    /** Appui long sur une appli : déplacer, mettre en premier, ou ouvrir sa fiche. */
    private fun appMenu(a: App) {
        val choices = arrayOf("Déplacer", "Mettre en premier", "Infos de l'appli")
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(a.label)
            .setItems(choices) { _, i ->
                when (i) {
                    0 -> startMove(a)
                    1 -> { moveTo(a, 0); toast("${a.label} est en premier") }
                    2 -> appInfo(a)
                }
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    // ---------------------------------------------------------------- tri de la page Applis

    private lateinit var sortChips: LinearLayout
    private var appSort = 0 // 0 : mon ordre, 1 : A → Z, 2 : récentes

    private fun gridApps(): List<App> = when (appSort) {
        1 -> apps.sortedBy { it.label.lowercase() }
        2 -> apps.sortedByDescending { it.installed }
        else -> apps
    }

    private fun buildSortChips(): LinearLayout {
        appSort = prefs.getInt("app_sort", 0)
        sortChips = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, 0, 0, dp(6)) }
        listOf("Mon ordre", "A → Z", "Récentes").forEachIndexed { i, label ->
            sortChips.addView(TextView(this).apply {
                text = label
                textSize = 14f
                typeface = labelFont
                setPadding(dp(16), dp(7), dp(16), dp(7))
                isFocusable = true
                setOnClickListener { setAppSort(i) }
                setOnFocusChangeListener { _, _ -> styleSortChips() }
            }, wrapParams(end = 8))
        }
        styleSortChips()
        return sortChips
    }

    private fun setAppSort(i: Int) {
        appSort = i
        prefs.edit().putInt("app_sort", i).apply()
        styleSortChips()
        appsGrid.removeAllViews()
        for (x in gridApps()) appsGrid.addView(roundApp(x, withLabel = true))
    }

    private fun styleSortChips() {
        for (i in 0 until sortChips.childCount) {
            val c = sortChips.getChildAt(i) as TextView
            c.background = rounded(when {
                c.hasFocus() -> fg
                i == appSort -> accent
                else -> pill
            }, 99)
            c.setTextColor(if (c.hasFocus() || i == appSort) bg else fg)
        }
    }

    private fun startMove(a: App) {
        // Le déplacement se fait dans « Mon ordre » : la grille y revient si elle était triée
        if (currentTab == TAB_APPS && appSort != 0) setAppSort(0)
        movingPkg = a.pkg
        toast("◀ ▶ pour déplacer ${a.label}, puis OK pour valider")
        refocusApp(a.pkg)
    }

    private fun endMove() {
        val p = movingPkg ?: return
        movingPkg = null
        refocusApp(p)
    }

    private fun moveTo(a: App, index: Int) {
        val l = apps.toMutableList()
        val from = l.indexOfFirst { it.pkg == a.pkg }
        if (from < 0) return
        val to = index.coerceIn(0, l.size - 1)
        if (from == to) return
        l.add(to, l.removeAt(from))
        apps = l
        prefs.edit().putString("app_order", l.joinToString(",") { it.pkg }).apply()
        rebuildAppRows()
        refocusApp(a.pkg)
    }

    private fun rebuildAppRows() {
        myAppsRow.removeAllViews()
        for (x in apps) myAppsRow.addView(roundApp(x, withLabel = false))
        appsGrid.removeAllViews()
        for (x in gridApps()) appsGrid.addView(roundApp(x, withLabel = true))
    }

    /** Remet la sélection sur l'appli (dans la rangée ou la grille affichée) et montre si elle se déplace. */
    private fun refocusApp(pkg: String) {
        val i = apps.indexOfFirst { it.pkg == pkg }
        if (i < 0) return
        val list = if (currentTab == TAB_APPS) appsGrid else myAppsRow
        val v: View? = (list.getChildAt(if (currentTab == TAB_APPS) gridApps().indexOfFirst { it.pkg == pkg } else i) as? ViewGroup)?.getChildAt(0)
        v?.post {
            v.requestFocus()
            // orange pendant le déplacement, anneau normal de sélection une fois validé
            val moving = movingPkg == pkg
            v.foreground = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setStroke(dp(if (moving) 4 else 3), if (moving) Color.parseColor("#F5A524") else fg)
            }
        }
    }

    private fun moveKeys(a: App, code: Int, ev: KeyEvent): Boolean {
        val center = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER
        if (center && ev.action == KeyEvent.ACTION_UP && swallowUp) { swallowUp = false; return true }
        if (movingPkg != a.pkg) return false
        if (ev.action != KeyEvent.ACTION_DOWN) return true
        val i = apps.indexOfFirst { it.pkg == a.pkg }
        val step = if (currentTab == TAB_APPS) appsGrid.columnCount else 1
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> moveTo(a, i - 1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveTo(a, i + 1)
            KeyEvent.KEYCODE_DPAD_UP -> if (currentTab == TAB_APPS) moveTo(a, i - step)
            KeyEvent.KEYCODE_DPAD_DOWN -> if (currentTab == TAB_APPS) moveTo(a, i + step)
            KeyEvent.KEYCODE_BACK -> endMove()
            else -> if (center) { swallowUp = true; endMove() }
        }
        return true
    }

    /** La liste des applis (icônes, bannières…) est lue en arrière-plan : l'écran s'affiche sans attendre. */
    private fun refreshApps() {
        Thread {
            val l = try { loadApps() } catch (_: Exception) { return@Thread }
            runOnUiThread {
                apps = l
                canalTab.text = canalLabel()
                rebuildAppRows()
                fillSelection()
            }
        }.start()
    }

    // ---------------------------------------------------------------- films et séries

    private fun loadShows() {
        Thread {
            val list = try { Content.loadShows(BuildConfig.TMDB_KEY) } catch (_: Exception) { emptyList() }
            val cr = try { Content.loadProvider(BuildConfig.TMDB_KEY, 283, "Crunchyroll") } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (cr.isNotEmpty()) crunchy = cr
                if (list.isNotEmpty()) {
                    shows = list
                    showsLoadedAt = System.currentTimeMillis()
                    saveShows()
                    // La bannière reste sur le titre affiché s'il fait encore partie de la sélection
                    val current = featured.getOrNull(featuredIndex)
                    featured = list.take(6)
                    featuredIndex = featured.indexOfFirst { current != null && it.id == current.id && it.tmdbType == current.tmdbType }.coerceAtLeast(0)
                }
                fillSelection()
                showFeatured()
            }
        }.start()
    }

    private fun loadVideos() {
        Thread {
            val l = try { Content.loadYoutube() } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (l.isNotEmpty()) {
                    videos = l; videosLoadedAt = System.currentTimeMillis()
                    try {
                        java.io.File(filesDir, "youtube.json").writeText(Content.videosToJson(l))
                        prefs.edit().putLong("videos_at", videosLoadedAt).apply()
                    } catch (_: Exception) {}
                    fillSelection()
                }
            }
        }.start()
    }

    /** Ouvre la vidéo directement dans l'appli YouTube de la télé. */
    private fun openVideo(v: Video) {
        val url = Uri.parse("https://www.youtube.com/watch?v=" + v.id)
        val pkg = findApp(YOUTUBE, "youtube")?.pkg ?: YOUTUBE
        if (tryStart(Intent(Intent.ACTION_VIEW, url).setPackage(pkg))) return
        if (tryStart(Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:" + v.id)))) return
        if (!tryStart(Intent(Intent.ACTION_VIEW, url))) toast("Impossible d'ouvrir YouTube")
    }

    private fun findApp(pkg: String, name: String): App? =
        apps.firstOrNull { it.pkg == pkg } ?: apps.firstOrNull { it.label.contains(name, ignoreCase = true) }

    private fun fillSelection() {
        // YouTube : dernières vidéos des chaînes choisies
        youtubeRow.removeAllViews()
        val ytApp = findApp(YOUTUBE, "youtube")
        for (v in videos) youtubeRow.addView(landscapeCard(v.title, v.channel, v.thumb) { openVideo(v) })
        youtubeTitle.visibility = if (videos.isNotEmpty()) View.VISIBLE else View.GONE
        (youtubeRow.parent as? View)?.visibility = youtubeTitle.visibility
        (youtubeTitle.getChildAt(0) as? ImageView)?.setImageDrawable(ytApp?.icon)

        // Crunchyroll : seulement si l'appli est installée (reconnue par son nom)
        crunchyRow.removeAllViews()
        val crApp = findApp(CRUNCHYROLL, "crunchyroll")
        val hasCr = crApp != null && crunchy.isNotEmpty()
        if (hasCr) for (s in crunchy) crunchyRow.addView(landscapeCard(s))
        crunchyTitle.visibility = if (hasCr) View.VISIBLE else View.GONE
        (crunchyRow.parent as? View)?.visibility = crunchyTitle.visibility
        (crunchyTitle.getChildAt(0) as? ImageView)?.setImageDrawable(crApp?.icon)
        selectionRow.removeAllViews()
        filmsRow.removeAllViews()
        seriesRow.removeAllViews()
        if (shows.isNotEmpty()) {
            for (s in shows.take(20)) selectionRow.addView(posterCard(s))
            val films = shows.filter { it.kind == "Film" }
            val series = shows.filter { it.kind == "Série" && it.tmdbType.isNotEmpty() }
            for (s in films) filmsRow.addView(posterCard(s))
            for (s in series) seriesRow.addView(posterCard(s))
            filmsTitle.visibility = if (films.isEmpty()) View.GONE else View.VISIBLE
            seriesTitle.visibility = if (series.isEmpty()) View.GONE else View.VISIBLE
            (filmsRow.parent as? View)?.visibility = filmsTitle.visibility
            (seriesRow.parent as? View)?.visibility = seriesTitle.visibility
        } else {
            // Pas encore de films/séries (pas d'internet) : on montre les bannières des applis
            for (a in apps.filter { it.banner != null }) selectionRow.addView(bannerCard(a))
            filmsTitle.visibility = View.GONE
            seriesTitle.visibility = View.GONE
            (filmsRow.parent as? View)?.visibility = View.GONE
            (seriesRow.parent as? View)?.visibility = View.GONE
        }
    }

    private fun showFeatured() {
        val s = featured.getOrNull(featuredIndex)
        val focused = heroText.findFocus()
        if (s == null) {
            heroToken++
            heroA.setImageDrawable(null); heroB.setImageDrawable(null)
            heroSource.visibility = View.GONE
            heroLogo.visibility = View.GONE
            heroTitle.visibility = View.VISIBLE
            heroTitle.text = "Bienvenue"
            heroInfo.removeAllViews()
            heroLine.text = "Les films et séries du moment s'affichent ici dès que la télé est connectée à internet."
            heroLine.visibility = View.VISIBLE
            for (b in listOf(heroOpen, heroTrailer, heroMore)) b.visibility = View.GONE
            dots.removeAllViews(); dotFill = null
            return
        }
        showHeroImage(s.backdrop ?: s.poster)
        // Le titre suivant est préparé pendant que celui-ci s'affiche : le changement est immédiat.
        featured.getOrNull((featuredIndex + 1) % featured.size)?.let {
            Images.preload(it.backdrop ?: it.poster, 1280)
            Images.preload(it.logo, 600, alpha = true)
            ensureDetails(it) { Images.preload(it.logo, 600, alpha = true) }
        }
        // Logo, note et bande-annonce manquants (ancienne copie locale) : on les cherche, puis la bannière se complète
        ensureDetails(s) {
            refreshHeroDetails(s)
            if (detail.visibility == View.VISIBLE && detail.tag === s) openShow(s)
        }

        heroSource.text = s.platform.ifEmpty { "Tendance" }.uppercase()
        heroSource.background = rounded(brandColor(s.platform), 6)
        heroSource.visibility = View.VISIBLE

        // Logo si disponible (déjà en mémoire la plupart du temps), sinon le titre écrit
        heroTitle.text = s.name
        heroTitle.visibility = View.VISIBLE
        heroLogo.visibility = View.GONE
        heroLogo.tag = s.logo
        if (s.logo != null) Images.get(s.logo, 600, alpha = true) { bmp ->
            if (bmp != null && heroLogo.tag == s.logo) {
                heroLogo.setImageBitmap(bmp)
                heroLogo.visibility = View.VISIBLE
                heroTitle.visibility = View.GONE
            }
        }

        fillInfo(heroInfo, s)
        heroLine.text = s.summary
        heroLine.visibility = if (s.summary.isBlank()) View.GONE else View.VISIBLE

        heroOpen.text = if (s.platform.isNotEmpty()) "Regarder sur ${s.platform}" else "Regarder"
        heroOpen.visibility = if (s.platform.isNotEmpty()) View.VISIBLE else View.GONE
        heroTrailer.visibility = if (s.trailer != null) View.VISIBLE else View.GONE
        heroMore.visibility = View.VISIBLE
        // Le bouton sélectionné a disparu (ce titre n'a pas de bande-annonce…) : sélection sur le premier
        if (focused != null && focused.visibility != View.VISIBLE) heroButtons().firstOrNull()?.requestFocus()

        dots.removeAllViews(); dotFill = null
        if (featured.size > 1) featured.indices.forEach { i ->
            if (i == featuredIndex) {
                // Le point du titre affiché se remplit jusqu'au passage au suivant
                val track = FrameLayout(this).apply { background = rounded(0x55FFFFFF, 99); clipToOutline = true }
                val fill = View(this).apply { background = rounded(fg, 99); pivotX = 0f; scaleX = 0f }
                track.addView(fill, FrameLayout.LayoutParams(MATCH, MATCH))
                dotFill = fill
                dots.addView(track, LinearLayout.LayoutParams(dp(28), dp(6)).apply { marginStart = dp(6) })
            } else {
                dots.addView(View(this).apply { background = rounded(Color.parseColor("#6B7587"), 99) },
                    LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginStart = dp(6) })
            }
        }
        animateHeroText()
        scheduleRotate()
    }

    /** Charge une seule fois logo, note et bande-annonce d'un titre, puis appelle done() sur l'écran. */
    private fun ensureDetails(s: Show, done: () -> Unit) {
        if (s.detailsLoaded || s.tmdbType.isEmpty() || BuildConfig.TMDB_KEY.isBlank()) return
        s.detailsLoaded = true
        Thread {
            val ok = try { Content.loadDetails(BuildConfig.TMDB_KEY, s); true } catch (_: Exception) { false }
            runOnUiThread {
                if (!ok) { s.detailsLoaded = false; return@runOnUiThread }
                saveShows()
                done()
            }
        }.start()
    }

    /** Complète la bannière affichée sans la relancer (pas de nouvelle animation). */
    private fun refreshHeroDetails(s: Show) {
        if (featured.getOrNull(featuredIndex) !== s) return
        fillInfo(heroInfo, s)
        val hadFocus = heroText.findFocus()
        heroTrailer.visibility = if (s.trailer != null) View.VISIBLE else View.GONE
        if (hadFocus != null && hadFocus.visibility != View.VISIBLE) heroButtons().firstOrNull()?.requestFocus()
        heroLogo.tag = s.logo
        if (s.logo != null) Images.get(s.logo, 600, alpha = true) { bmp ->
            if (bmp != null && heroLogo.tag == s.logo && featured.getOrNull(featuredIndex) === s) {
                heroLogo.setImageBitmap(bmp)
                heroLogo.alpha = 0f
                heroLogo.visibility = View.VISIBLE
                heroTitle.visibility = View.GONE
                heroLogo.animate().alpha(1f).setStartDelay(0).setDuration(400).start()
            }
        }
    }

    /** Ligne d'infos : étiquette « Nouveau », note ★, type · année · genres. */
    private fun fillInfo(row: LinearLayout, s: Show) {
        row.removeAllViews()
        if (s.tag.isNotEmpty()) row.addView(TextView(this).apply {
            text = s.tag.uppercase()
            setTextColor(bg); textSize = 11f; typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.06f
            setPadding(dp(8), dp(3), dp(8), dp(3))
            background = rounded(accent, 4)
        }, wrapParams(end = 12))
        if (s.rating > 0) row.addView(TextView(this).apply {
            text = "★ " + String.format(Locale.FRANCE, "%.1f", s.rating)
            setTextColor(Color.parseColor("#F5C518")); textSize = 15f; typeface = labelFont
        }, wrapParams(end = 12))
        row.addView(TextView(this).apply {
            text = metaLine(s)
            setTextColor(muted); textSize = 15f
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
    }

    /** Prochain passage automatique, en pause tant qu'un bouton de la bannière est sélectionné. */
    private fun scheduleRotate() {
        handler.removeCallbacks(rotate)
        val fill = dotFill ?: return
        fill.animate().cancel()
        if (!resumed || featured.size < 2 || heroText.hasFocus()) return
        handler.postDelayed(rotate, ROTATE_MS)
        fill.scaleX = 0f
        fill.animate().scaleX(1f).setStartDelay(0).setDuration(ROTATE_MS)
            .setInterpolator(LinearInterpolator()).start()
    }

    /** La nouvelle image apparaît en fondu sur l'ancienne, puis zoome et glisse lentement. */
    private fun showHeroImage(url: String?) {
        val token = ++heroToken
        Images.get(url, 1280) { bmp ->
            if (bmp == null || token != heroToken) return@get
            val front = if (heroFront == 0) heroA else heroB
            val back = if (heroFront == 0) heroB else heroA
            back.animate().cancel()
            back.setImageBitmap(bmp)
            back.alpha = 0f
            kenBurns(back, featuredIndex)
            back.animate().alpha(1f).setStartDelay(0).setDuration(700)
                .setInterpolator(DecelerateInterpolator()).start()
            front.animate().alpha(0f).setStartDelay(0).setDuration(700)
                .setInterpolator(DecelerateInterpolator()).start()
            heroFront = 1 - heroFront
            ambientTo(dominantColor(bmp))
        }
    }

    /** Effet « Ken Burns » : zoom lent, vers la gauche ou la droite selon le titre. */
    private fun kenBurns(v: View, i: Int) {
        val dir = if (i % 2 == 0) 1f else -1f
        v.scaleX = 1.04f; v.scaleY = 1.04f
        v.translationX = dir * dp(8)
        v.animate().scaleX(1.13f).scaleY(1.13f).translationX(-dir * dp(22))
            .setStartDelay(0).setDuration(ROTATE_MS + 3000).setInterpolator(LinearInterpolator()).start()
    }

    /** Logo, infos, résumé et boutons entrent l'un après l'autre. */
    private fun animateHeroText() {
        for (i in 0 until heroText.childCount) {
            val c = heroText.getChildAt(i)
            if (c.hasFocus()) continue // les boutons ne bougent pas sous la télécommande
            c.animate().cancel()
            c.alpha = 0f
            c.translationX = dp(28).toFloat()
            c.animate().alpha(1f).translationX(0f).setStartDelay(150L + i * 70L).setDuration(450)
                .setInterpolator(DecelerateInterpolator()).start()
        }
    }

    /** Couleur dominante de l'image, ravivée, pour la lueur sous les rangées. */
    private fun dominantColor(b: Bitmap): Int {
        val s = Bitmap.createScaledBitmap(b, 12, 7, true)
        var r = 0L; var g = 0L; var bl = 0L
        for (x in 0 until 12) for (y in 0 until 7) {
            val p = s.getPixel(x, y)
            r += Color.red(p); g += Color.green(p); bl += Color.blue(p)
        }
        if (s !== b) s.recycle()
        val hsv = FloatArray(3)
        Color.RGBToHSV((r / 84).toInt(), (g / 84).toInt(), (bl / 84).toInt(), hsv)
        hsv[1] = (hsv[1] * 1.6f).coerceIn(0.35f, 0.85f)
        hsv[2] = 0.5f
        return Color.HSVToColor(0x73, hsv)
    }

    private fun ambientTo(c: Int) {
        val from = ambientColor
        ambientColor = c
        ValueAnimator.ofObject(ArgbEvaluator(), from, c).apply {
            duration = 900
            addUpdateListener { a ->
                (ambient.background as? GradientDrawable)?.setColors(intArrayOf(0, a.animatedValue as Int))
            }
            start()
        }
    }

    private fun heroButtons() = listOf<View>(heroOpen, heroTrailer, heroMore).filter { it.visibility == View.VISIBLE }

    /** Icône (Material Symbols) devant le texte d'un bouton, de la couleur du texte. */
    private fun withIcon(t: TextView, icon: Int, size: Int) {
        val d = getDrawable(icon)?.mutate() ?: return
        d.setBounds(0, 0, dp(size), dp(size))
        t.setCompoundDrawablesRelative(d, null, null, null)
        t.compoundDrawablePadding = dp(8)
        t.compoundDrawableTintList = ColorStateList.valueOf(fg)
    }

    /** Même effet de sélection partout : légère lueur blanche autour de l'élément. */
    private fun glow(v: View, on: Boolean) {
        v.elevation = if (on) dp(10).toFloat() else 0f
        if (Build.VERSION.SDK_INT >= 28) {
            v.outlineAmbientShadowColor = Color.WHITE
            v.outlineSpotShadowColor = Color.WHITE
        }
    }

    /** Bouton de la bannière : verre au repos, blanc quand il est sélectionné. ◀ / ▶ aux bords : titre précédent / suivant. */
    private fun heroButton(label: String, icon: Int, primary: Boolean = false, nav: Boolean = true, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 16f
        typeface = labelFont
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(if (primary) 20 else 16), dp(11), dp(if (primary) 24 else 20), dp(11))
        withIcon(this, icon, 20)
        isFocusable = true
        background = if (primary) rounded(0x59FFFFFF, 99) else glass()
        setTextColor(fg)
        setOnClickListener { action() }
        setOnFocusChangeListener { v, f ->
            v.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setStartDelay(0).setDuration(120).start()
            glow(v, f)
            v.background = when {
                f -> rounded(Color.WHITE, 99)
                primary -> rounded(0x59FFFFFF, 99)
                else -> glass()
            }
            setTextColor(if (f) bg else fg)
            compoundDrawableTintList = ColorStateList.valueOf(if (f) bg else fg)
            handler.post { scheduleRotate() }
        }
        setOnKeyListener { v, code, ev ->
            if (!nav || ev.action != KeyEvent.ACTION_DOWN || featured.size < 2) return@setOnKeyListener false
            val visible = heroButtons()
            when {
                code == KeyEvent.KEYCODE_DPAD_LEFT && visible.firstOrNull() === v -> {
                    featuredIndex = (featuredIndex - 1 + featured.size) % featured.size; showFeatured(); true
                }
                code == KeyEvent.KEYCODE_DPAD_RIGHT && visible.lastOrNull() === v -> {
                    featuredIndex = (featuredIndex + 1) % featured.size; showFeatured(); true
                }
                else -> false
            }
        }
    }

    /** Couleur de la pastille de chaque plateforme. */
    private fun brandColor(platform: String) = when (platform) {
        "Netflix" -> Color.parseColor("#E50914")
        "Prime Video" -> Color.parseColor("#00A8E1")
        "Disney+" -> Color.parseColor("#113CCF")
        "Apple TV+" -> Color.parseColor("#2B2B2B")
        "HBO Max", "Max" -> Color.parseColor("#5822B4")
        "Paramount+" -> Color.parseColor("#0064FF")
        "Canal+" -> Color.parseColor("#1A1A1A")
        "Crunchyroll" -> Color.parseColor("#F47521")
        else -> Color.parseColor("#3D5AFE")
    }

    /** Ouvre la bande-annonce dans l'appli YouTube de la télé. */
    private fun openTrailer(key: String) {
        val url = Uri.parse("https://www.youtube.com/watch?v=$key")
        val pkg = findApp(YOUTUBE, "youtube")?.pkg ?: YOUTUBE
        if (tryStart(Intent(Intent.ACTION_VIEW, url).setPackage(pkg))) return
        if (tryStart(Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$key")))) return
        if (!tryStart(Intent(Intent.ACTION_VIEW, url))) toast("Impossible d'ouvrir la bande-annonce")
    }

    private fun metaLine(s: Show) =
        listOf(s.kind, s.year, s.genres.take(2).joinToString(" · ")).filter { it.isNotBlank() }.joinToString("  ·  ")

    /** Ouvre l'appli de la plateforme. Renvoie false si elle n'est pas installée. */
    private fun openPlatform(s: Show): Boolean {
        if (s.platform == "Canal+") canalApp()?.let { launch(it); return true }
        val pkgs = Content.platformApps[s.platform] ?: emptyList()
        for (p in pkgs) if (openPackage(p)) return true
        return false
    }

    /** Bouton de la grande bannière : regarder directement, sinon la fiche. */
    private fun watchOrDetail(s: Show) {
        if (s.platform.isEmpty() || !openPlatform(s)) openShow(s)
    }

    /** Élément sélectionné avant d'ouvrir une fiche ou le panneau : on y revient à la fermeture. */
    private var returnFocus: View? = null

    private fun rememberFocus() {
        if (detail.visibility != View.VISIBLE && quickPanel.visibility != View.VISIBLE) returnFocus = currentFocus
    }

    private fun restoreFocus() {
        returnFocus?.takeIf { it.isShown }?.requestFocus()
        returnFocus = null
    }

    private fun closeDetail() {
        detail.visibility = View.GONE
        restoreFocus()
    }

    /** Fiche du film ou de la série, en plein écran, dans le même style que la bannière. */
    private fun openShow(s: Show) {
        rememberFocus()
        detail.removeAllViews()
        detail.tag = s
        val back = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        Images.load(s.backdrop ?: s.poster, back, 1280)
        detail.addView(back, FrameLayout.LayoutParams(MATCH, MATCH))
        detail.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0xF50B0E14.toInt(), 0xD90B0E14.toInt(), 0x400B0E14))
        }, FrameLayout.LayoutParams(MATCH, MATCH))
        detail.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0, 0xE60B0E14.toInt()))
        }, FrameLayout.LayoutParams(MATCH, MATCH).apply { topMargin = dp(260) })

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false; clipToPadding = false
            setPadding(dp(56), dp(64), 0, 0)
        }
        col.addView(TextView(this).apply {
            text = s.platform.ifEmpty { "Tendance" }.uppercase()
            setTextColor(Color.WHITE); textSize = 11f; typeface = Typeface.DEFAULT_BOLD
            letterSpacing = 0.1f
            setPadding(dp(10), dp(4), dp(10), dp(4))
            background = rounded(brandColor(s.platform), 6)
        }, wrapParams())
        val title = TextView(this).apply {
            text = s.name
            setTextColor(fg); textSize = 38f; typeface = titleFont
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        val logo = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_START
            adjustViewBounds = true
            maxHeight = dp(100); maxWidth = dp(460)
            visibility = View.GONE
        }
        col.addView(logo, LinearLayout.LayoutParams(WRAP, WRAP).apply { topMargin = dp(12) })
        col.addView(title, LinearLayout.LayoutParams(dp(600), WRAP).apply { topMargin = dp(8) })
        if (s.logo != null) Images.get(s.logo, 600, alpha = true) { bmp ->
            if (bmp != null) { logo.setImageBitmap(bmp); logo.visibility = View.VISIBLE; title.visibility = View.GONE }
        }
        val info = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        fillInfo(info, s)
        col.addView(info, wrapParams().apply { topMargin = dp(12) })
        col.addView(TextView(this).apply {
            text = s.summary.ifBlank { "Pas de résumé disponible." }
            setTextColor(Color.parseColor("#E3E7ED")); textSize = 15f
            setLineSpacing(0f, 1.25f)
            maxLines = 6; ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(dp(560), WRAP).apply { topMargin = dp(12) })

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; clipChildren = false; clipToPadding = false }
        var first: View? = null
        if (s.platform.isNotEmpty()) {
            val watch = heroButton("Regarder sur ${s.platform}", R.drawable.ms_play_arrow, primary = true, nav = false) {
                if (!openPlatform(s)) toast("L'appli ${s.platform} n'est pas installée sur la télé")
            }
            buttons.addView(watch, wrapParams(end = 12)); first = watch
        }
        s.trailer?.let { key ->
            val tr = heroButton("Bande-annonce", R.drawable.ms_movie, nav = false) { openTrailer(key) }
            buttons.addView(tr, wrapParams(end = 12)); if (first == null) first = tr
        }
        val close = heroButton("Fermer", R.drawable.ms_close, nav = false) { closeDetail() }
        buttons.addView(close)
        col.addView(buttons, wrapParams().apply { topMargin = dp(20) })
        detail.addView(col, FrameLayout.LayoutParams(MATCH, MATCH))
        detail.visibility = View.VISIBLE
        val f = first ?: close
        f.post { f.requestFocus() }

        // Logo, note et bande-annonce pas encore chargés pour ce titre : on les cherche, puis la fiche se met à jour
        ensureDetails(s) { if (detail.visibility == View.VISIBLE && detail.tag === s) openShow(s) }
    }

    // ---------------------------------------------------------------- actualités

    private fun loadNews(force: Boolean = false) {
        if (!force && news.isNotEmpty() && System.currentTimeMillis() - newsLoadedAt < 20 * 60_000L) {
            showNews(); return
        }
        if (news.isNotEmpty()) showNews() // ancienne copie tout de suite, la nouvelle arrive derrière
        else { newsList.removeAllViews(); newsList.addView(infoText("Chargement des actualités…")) }
        Thread {
            val list = try { Content.loadNews() } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (list.isNotEmpty()) { news = list; newsLoadedAt = System.currentTimeMillis(); saveNews() }
                if (newsList.findFocus() == null || list.isNotEmpty() && newsList.childCount <= 1) showNews()
            }
        }.start()
    }

    private fun showNews() {
        newsList.removeAllViews()
        val shown = if (newsFilter == null) news.distinctBy { it.title.lowercase() }.take(60) else news.filter { it.source == newsFilter }
        if (shown.isEmpty()) {
            newsList.addView(infoText(
                if (news.isEmpty()) "Impossible de charger les actualités. Vérifie la connexion internet."
                else "Aucun article pour cette source."
            ))
            return
        }
        // 3 cartes par ligne, sur toute la largeur de l'écran
        val screenDp = (resources.displayMetrics.widthPixels / resources.displayMetrics.density).toInt()
        val w = (screenDp - 96 - 2 * 22) / 3
        shown.forEachIndexed { i, n -> newsList.addView(newsCard(n, w, last = i % 3 == 2)) }
    }

    /** Carte d'article au format RFI : grande photo, rubrique, titre, source et heure. */
    private fun newsCard(n: News, w: Int, last: Boolean): View {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusable = true
            setOnClickListener { openNews(n) }
        }
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.parseColor("#232F55"), 6)
            clipToOutline = true
        }
        Images.load(n.image, img, 700)
        card.addView(img, LinearLayout.LayoutParams(MATCH, dp(w * 9 / 16)))

        val tags = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12), 0, 0)
        }
        if (n.link.contains("podcast", ignoreCase = true)) {
            tags.addView(TextView(this).apply {
                text = "PODCAST"
                setTextColor(Color.parseColor("#3A1820")); textSize = 11f; typeface = Typeface.DEFAULT_BOLD
                letterSpacing = 0.04f
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = rounded(Color.parseColor("#F4C9D2"), 3)
            }, wrapParams(end = 10))
        }
        tags.addView(TextView(this).apply {
            text = (n.category.ifBlank { n.source }).uppercase()
            setTextColor(muted); textSize = 12f
            letterSpacing = 0.06f
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(tags)
        card.addView(TextView(this).apply {
            text = n.title
            setTextColor(fg); textSize = 17f; typeface = Typeface.DEFAULT_BOLD
            setLineSpacing(0f, 1.15f)
            maxLines = 3; ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(8), 0, dp(8))
        })
        card.addView(TextView(this).apply {
            text = listOf(n.source, Content.ago(n.date)).filter { it.isNotBlank() }.joinToString("   |   ")
            setTextColor(muted); textSize = 12f
        })
        card.setOnFocusChangeListener { v, f ->
            v.animate().scaleX(if (f) 1.04f else 1f).scaleY(if (f) 1.04f else 1f).setDuration(120).start()
            v.elevation = if (f) dp(8).toFloat() else 0f
            img.foreground = if (f) GradientDrawable().apply {
                cornerRadius = dp(6).toFloat(); setStroke(dp(3), accent)
            } else null
            v.background = if (f) rounded(Color.parseColor("#1A2030"), 8) else null
        }
        card.layoutParams = GridLayout.LayoutParams().apply {
            width = dp(w)
            setMargins(0, 0, if (last) 0 else dp(22), dp(28))
        }
        return card
    }

    /** Fiche de l'article, lisible directement sur la télé. */
    private fun openNews(n: News) {
        rememberFocus()
        detail.removeAllViews()
        detail.tag = null
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(28), dp(24), dp(28), dp(24))
            background = rounded(panel, 20)
        }
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.parseColor("#232F55"), 12)
            clipToOutline = true
            visibility = if (n.image != null) View.VISIBLE else View.GONE
        }
        Images.load(n.image, img, 900)
        card.addView(img, LinearLayout.LayoutParams(MATCH, dp(200)).apply { bottomMargin = dp(14) })
        card.addView(TextView(this).apply {
            text = listOf(n.source, Content.ago(n.date)).filter { it.isNotBlank() }.joinToString("  ·  ")
            setTextColor(accent); textSize = 13f; typeface = Typeface.DEFAULT_BOLD
        })
        card.addView(TextView(this).apply {
            text = n.title
            setTextColor(fg); textSize = 24f; typeface = labelFont
            setPadding(0, dp(6), 0, dp(10))
        })
        card.addView(TextView(this).apply {
            text = n.summary.ifBlank { "Pas de résumé pour cet article." }
            setTextColor(muted); textSize = 16f
            setLineSpacing(0f, 1.25f)
        })
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(16), 0, 0) }
        val close = actionButton("Fermer", R.drawable.ms_close) { closeDetail() }
        buttons.addView(close, wrapParams(end = 12))
        val view = Intent(Intent.ACTION_VIEW, Uri.parse(n.link))
        if (n.link.startsWith("https://") && view.resolveActivity(packageManager) != null) {
            buttons.addView(actionButton("Lire l'article complet", R.drawable.ms_info) { tryStart(view) })
        }
        card.addView(buttons)
        val sv = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(card) }
        detail.addView(sv, FrameLayout.LayoutParams(dp(720), MATCH, Gravity.CENTER_HORIZONTAL).apply {
            topMargin = dp(30); bottomMargin = dp(30)
        })
        detail.visibility = View.VISIBLE
        close.post { close.requestFocus() }
    }

    private fun styleChips() {
        for (i in 0 until newsChips.childCount) {
            val c = newsChips.getChildAt(i) as TextView
            val active = c.tag == newsFilter
            c.background = rounded(when {
                c.hasFocus() -> fg
                active -> accent
                else -> pill
            }, 99)
            c.setTextColor(if (c.hasFocus() || active) bg else fg)
        }
    }

    // ---------------------------------------------------------------- éléments de l'écran

    private fun posterCard(s: Show): View {
        val card = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.parseColor("#1E2D4A"), 12)
            clipToOutline = true
            contentDescription = "${s.name} sur ${s.platform}"
            isFocusable = true
            setOnClickListener { openShow(s) }
        }
        Images.load(s.poster, card, 300)
        card.contentDescription = s.name + if (s.platform.isNotEmpty()) " sur ${s.platform}" else ""
        // Titre et plateforme sous l'affiche sélectionnée
        val name = focusLabel(s.name, fg, 13f, labelFont)
        val where = focusLabel(listOf(s.platform, s.year).filter { it.isNotBlank() }.joinToString(" · "), muted, 11f, null)
        card.setOnFocusChangeListener { _, f ->
            val v = if (f) View.VISIBLE else View.INVISIBLE
            name.visibility = v; where.visibility = v
        }
        focusEffect(card, ring = true, radius = 12)
        return labeledCell(card, dp(98), dp(140), listOf(name, where), end = 12)
    }

    /** Petit texte caché, affiché seulement quand l'élément au-dessus est sélectionné. */
    private fun focusLabel(t: String, color: Int, size: Float, font: Typeface?) = TextView(this).apply {
        text = t
        setTextColor(color); textSize = size
        if (font != null) typeface = font
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        gravity = Gravity.CENTER_HORIZONTAL
        setShadowLayer(dp(4).toFloat(), 0f, dp(1).toFloat(), 0x99000000.toInt())
        visibility = View.INVISIBLE
    }

    /** Élément + textes en dessous ; les textes peuvent déborder un peu sur les côtés sans pousser les voisins. */
    private fun labeledCell(top: View, w: Int, h: Int, labels: List<TextView>, end: Int): View {
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false; clipToPadding = false
        }
        cell.addView(top, LinearLayout.LayoutParams(w, h))
        val extra = dp(22)
        labels.forEachIndexed { i, l ->
            cell.addView(l, LinearLayout.LayoutParams(w + 2 * extra, WRAP).apply {
                marginStart = -extra; marginEnd = -extra
                topMargin = if (i == 0) dp(8) else 0
            })
        }
        cell.layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(end) }
        return cell
    }

    /** Titre de rangée façon Google TV : icône de l'appli + son nom. */
    private fun channelTitle(label: String, pkg: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(16), 0, dp(6))
        addView(ImageView(this@MainActivity).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageDrawable(apps.firstOrNull { it.pkg == pkg }?.icon)
        }, LinearLayout.LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(8) })
        addView(TextView(this@MainActivity).apply {
            text = label
            setTextColor(fg); textSize = 19f; typeface = labelFont
        })
    }

    private fun landscapeCard(s: Show): View =
        landscapeCard(s.name, "", s.backdrop ?: s.poster) { openShow(s) }

    /** Carte paysage (16:9) avec le titre qui apparaît sous la carte sélectionnée. */
    private fun landscapeCard(title: String, sub: String, image: String?, onOpen: () -> Unit): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; clipChildren = false }
        val img = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.parseColor("#1E2D4A"), 14)
            clipToOutline = true
            isFocusable = true
            contentDescription = title
            setOnClickListener { onOpen() }
        }
        Images.load(image, img, 420)
        val label = TextView(this).apply {
            text = if (sub.isNotEmpty()) "$title  ·  $sub" else title
            setTextColor(fg); textSize = 12f; typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            visibility = View.INVISIBLE
            setPadding(dp(2), dp(8), 0, 0)
        }
        img.setOnFocusChangeListener { v, f ->
            v.animate().scaleX(if (f) 1.08f else 1f).scaleY(if (f) 1.08f else 1f).setDuration(140).start()
            glow(v, f)
            v.foreground = if (f) GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setStroke(dp(3), fg) } else null
            label.visibility = if (f) View.VISIBLE else View.INVISIBLE
        }
        box.addView(img, LinearLayout.LayoutParams(dp(200), dp(112)))
        box.addView(label, LinearLayout.LayoutParams(dp(200), WRAP))
        box.layoutParams = LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(16) }
        return box
    }

    private fun bannerCard(a: App): View {
        val card = ImageView(this).apply {
            setImageDrawable(a.banner)
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = rounded(Color.parseColor("#1E2D4A"), 12)
            clipToOutline = true
            contentDescription = a.label
            isFocusable = true
            setOnClickListener { launch(a) }
            setOnLongClickListener { appInfo(a); true }
        }
        focusEffect(card, ring = true, radius = 12)
        card.layoutParams = LinearLayout.LayoutParams(dp(165), dp(93)).apply { marginEnd = dp(12) }
        return card
    }

    private val edgeColors = HashMap<String, Int?>()

    /** Couleur dominante du bord d'une icône (null si le bord est transparent). */
    private fun edgeColor(a: App): Int? = edgeColors.getOrPut(a.pkg) {
        try {
            val n = 48
            val bmp = android.graphics.Bitmap.createBitmap(n, n, android.graphics.Bitmap.Config.ARGB_8888)
            val c = Canvas(bmp)
            a.icon.setBounds(0, 0, n, n)
            a.icon.draw(c)
            var r = 0L; var g = 0L; var b = 0L; var k = 0; var total = 0
            for (i in 0 until n) for ((x, y) in listOf(i to 2, i to n - 3, 2 to i, n - 3 to i)) {
                total++
                val p = bmp.getPixel(x, y)
                if (Color.alpha(p) > 200) { r += Color.red(p); g += Color.green(p); b += Color.blue(p); k++ }
            }
            bmp.recycle()
            if (k * 2 < total) null else Color.rgb((r / k).toInt(), (g / k).toInt(), (b / k).toInt())
        } catch (_: Exception) { null }
    }

    private fun roundApp(a: App, withLabel: Boolean): View {
        // Pas de fond blanc : l'icône garde son propre fond, découpée en rond
        val circle = FrameLayout(this).apply {
            background = oval(pill, null)
            clipToOutline = true
            isFocusable = true
            contentDescription = a.label
            setOnClickListener { if (movingPkg == null) launch(a) }
            setOnLongClickListener { if (movingPkg == null) appMenu(a); true }
            setOnKeyListener { _, code, ev -> moveKeys(a, code, ev) }
        }
        val adaptive = Build.VERSION.SDK_INT >= 26 && a.icon is AdaptiveIconDrawable
        if (adaptive) {
            // Icône moderne : Android la dessine déjà en forme ronde avec son propre fond,
            // à la taille exacte du rond. Rien n'est recadré, donc rien n'est coupé.
            circle.addView(ImageView(this).apply {
                setImageDrawable(a.icon)
                scaleType = ImageView.ScaleType.FIT_XY
            }, FrameLayout.LayoutParams(MATCH, MATCH))
        } else {
            // Ancienne icône carrée : posée en entier au centre (sa diagonale tient dans le rond),
            // sur la couleur de son propre bord, pour que le fond paraisse continu.
            circle.background = oval(edgeColor(a) ?: pill, null)
            circle.addView(ImageView(this).apply {
                setImageDrawable(a.icon)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, FrameLayout.LayoutParams(dp(if (withLabel) 54 else 46), dp(if (withLabel) 54 else 46), Gravity.CENTER))
        }
        focusEffect(circle, ring = true, oval = true)

        if (!withLabel) {
            // Rangée « Mes applis » : le nom apparaît sous l'appli sélectionnée
            val name = focusLabel(a.label, fg, 13f, labelFont)
            val prev = circle.onFocusChangeListener
            circle.setOnFocusChangeListener { v, f ->
                prev?.onFocusChange(v, f)
                name.visibility = if (f) View.VISIBLE else View.INVISIBLE
            }
            return labeledCell(circle, dp(69), dp(69), listOf(name), end = 18)
        }
        val cell = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8), dp(10), dp(8), dp(10))
            clipChildren = false; clipToPadding = false // l'appli agrandie n'est pas coupée
        }
        cell.addView(circle, LinearLayout.LayoutParams(dp(80), dp(80)))
        val label = TextView(this).apply {
            text = a.label
            setTextColor(muted)
            textSize = 12f
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.CENTER
        }
        val prev = circle.onFocusChangeListener
        circle.setOnFocusChangeListener { v, f ->
            prev?.onFocusChange(v, f)
            label.setTextColor(if (f) fg else muted)
            label.typeface = if (f) labelFont else Typeface.DEFAULT
        }
        cell.addView(label, LinearLayout.LayoutParams(dp(104), WRAP).apply { topMargin = dp(8) })
        return cell
    }

    private fun tabView(label: String, index: Int): TextView = TextView(this).apply {
        text = label
        textSize = 15f
        typeface = labelFont
        gravity = Gravity.CENTER_HORIZONTAL
        // trait sous l'onglet affiché (place réservée sur tous les onglets : rien ne bouge)
        setPadding(dp(15), dp(7), dp(15), dp(3))
        compoundDrawablePadding = dp(2)
        isFocusable = true
        setOnClickListener { onTab(index) }
        setOnFocusChangeListener { _, _ -> styleTabs() }
    }

    private fun actionButton(label: String, icon: Int, action: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 16f
        typeface = labelFont
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(10), dp(20), dp(10))
        withIcon(this, icon, 20)
        isFocusable = true
        background = rounded(pill, 99)
        setTextColor(fg)
        setOnFocusChangeListener { v, f ->
            background = rounded(if (f) fg else pill, 99)
            setTextColor(if (f) bg else fg)
            compoundDrawableTintList = ColorStateList.valueOf(if (f) bg else fg)
            v.animate().scaleX(if (f) 1.06f else 1f).scaleY(if (f) 1.06f else 1f).setDuration(120).start()
            glow(v, f)
        }
        setOnClickListener { action() }
    }

    private fun infoText(t: String) = TextView(this).apply {
        text = t
        setTextColor(muted)
        textSize = 15f
        setPadding(0, dp(16), 0, dp(16))
    }

    private fun iconButton(icon: Int, label: String, size: Int = 32, filled: Boolean = false, action: () -> Unit): View {
        val v = ImageView(this).apply {
            setImageResource(icon)
            contentDescription = label
            setColorFilter(fg)
            val pad = dp(if (size > 34) 10 else 7)
            setPadding(pad, pad, pad, pad)
            background = if (filled) glass(oval = true) else oval(Color.TRANSPARENT, null)
            isFocusable = true
            setOnClickListener { action() }
            setOnFocusChangeListener { _, f ->
                background = if (f) oval(fg, null) else if (filled) glass(oval = true) else oval(Color.TRANSPARENT, null)
                setColorFilter(if (f) bg else fg)
            }
        }
        v.layoutParams = LinearLayout.LayoutParams(dp(size), dp(size))
        return v
    }

    private fun pillBox() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = glass()
        setPadding(dp(4), dp(4), dp(4), dp(4))
    }

    /** Effet « verre liquide » : fond translucide, reflet clair en haut, fin liseré lumineux. */
    private fun glass(oval: Boolean = false) = GradientDrawable(
        GradientDrawable.Orientation.TOP_BOTTOM,
        intArrayOf(0x52FFFFFF, 0x1FFFFFFF, 0x2E0B0E14)
    ).apply {
        if (oval) shape = GradientDrawable.OVAL else cornerRadius = dp(99).toFloat()
        setStroke(dp(1), 0x59FFFFFF)
    }

    private fun rowTitle(t: String) = TextView(this).apply {
        text = t
        setTextColor(fg)
        textSize = 19f
        typeface = labelFont
        setShadowLayer(dp(6).toFloat(), 0f, dp(1).toFloat(), 0x80000000.toInt())
        setPadding(0, dp(4), 0, dp(8))
    }

    private fun hScroll(content: View) = object : HorizontalScrollView(this) {
        // ◀ ▶ au bout d'une rangée : on reste au bout, sans sauter dans la rangée du dessus ou du dessous
        override fun focusSearch(focused: View?, direction: Int): View? {
            val sideways = direction == View.FOCUS_LEFT || direction == View.FOCUS_RIGHT
            if (!sideways) return super.focusSearch(focused, direction)
            return FocusFinder.getInstance().findNextFocus(this, focused, direction) ?: focused
        }
    }.apply {
        isHorizontalScrollBarEnabled = false
        // fondu sur les bords : on voit que la rangée continue
        isHorizontalFadingEdgeEnabled = true
        setFadingEdgeLength(dp(56))
        // de la marge autour : une carte agrandie (sélection) n'est jamais coupée
        setPadding(dp(8), dp(10), dp(8), dp(10))
        clipToPadding = false
        clipChildren = false
        (content as? ViewGroup)?.clipChildren = false
        addView(content)
        layoutParams = LinearLayout.LayoutParams(MATCH, WRAP).apply { marginStart = -dp(8); marginEnd = -dp(8) }
    }

    // ---------------------------------------------------------------- onglets et panneau

    private fun onTab(index: Int) {
        when (index) {
            TAB_CANAL -> openCanal()
            TAB_NEWS -> { selectTab(TAB_NEWS); loadNews() }
            else -> selectTab(index)
        }
    }

    private fun selectTab(index: Int) {
        currentTab = index
        val home = index == TAB_HOME
        heroBox.visibility = if (home) View.VISIBLE else View.GONE
        homeRows.visibility = if (home) View.VISIBLE else View.GONE
        newsPage.visibility = if (index == TAB_NEWS) View.VISIBLE else View.GONE
        appsPage.visibility = if (index == TAB_APPS) View.VISIBLE else View.GONE
        updateDim()
        if (this::scroll.isInitialized) scroll.scrollTo(0, 0)
        styleTabs()
    }

    private fun styleTabs() {
        tabs.forEachIndexed { i, t ->
            val focused = t.hasFocus()
            val current = i == currentTab
            t.background = rounded(if (focused) fg else Color.TRANSPARENT, 99)
            t.setTextColor(if (focused) bg else if (current) fg else muted)
            val bar = rounded(if (current) accent else Color.TRANSPARENT, 99).apply { setBounds(0, 0, dp(18), dp(3)) }
            t.setCompoundDrawablesRelative(null, null, null, bar)
        }
    }

    private fun showQuickPanel() {
        rememberFocus()
        quickPanel.visibility = View.VISIBLE
        refreshPanelStates()
        val list = (quickPanel.getChildAt(1) as ScrollView).getChildAt(0) as LinearLayout
        (0 until list.childCount).map { list.getChildAt(it) }.firstOrNull { it.isFocusable }?.requestFocus()
    }

    private fun hideQuickPanel() {
        if (quickPanel.visibility == View.VISIBLE) { quickPanel.visibility = View.GONE; restoreFocus() }
    }

    // ---------------------------------------------------------------- raccourci Canal+

    private fun canalApp(): App? {
        val chosen = prefs.getString("canal_pkg", null)
        if (chosen != null) apps.firstOrNull { it.pkg == chosen }?.let { return it }
        return apps.firstOrNull { it.label.contains("canal", ignoreCase = true) }
    }

    private fun canalLabel(): String {
        val chosen = prefs.getString("canal_pkg", null) ?: return "Canal+"
        return apps.firstOrNull { it.pkg == chosen }?.label ?: "Canal+"
    }

    private fun openCanal() {
        val a = canalApp()
        if (a != null) launch(a) else {
            toast("Choisis l'appli à ouvrir avec ce raccourci")
            chooseCanalApp()
        }
    }

    /** Choisir l'appli ouverte par l'onglet Canal+ (aussi : appui long sur l'onglet). */
    private fun chooseCanalApp() {
        if (apps.isEmpty()) return
        val labels = apps.map { it.label }.toTypedArray()
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Appli du raccourci Canal+")
            .setItems(labels) { _, i ->
                prefs.edit().putString("canal_pkg", apps[i].pkg).apply()
                canalTab.text = apps[i].label
                toast("Raccourci : ${apps[i].label}")
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    // ---------------------------------------------------------------- bouton Accueil

    private fun homeLockOn() = prefs.getBoolean(HomeRedirectService.PREF, false)

    private fun serviceEnabled(): Boolean {
        val list = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return list.split(':').any { it.startsWith(packageName + "/") }
    }

    /** Fixe ou annule Drivors TV comme écran du bouton Accueil. */
    private fun toggleHomeLock() {
        val on = !homeLockOn()
        prefs.edit().putBoolean(HomeRedirectService.PREF, on).apply()
        refreshHomeRow()
        if (on && !serviceEnabled()) {
            AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle("Une autorisation, une seule fois")
                .setMessage("Pour que le bouton Accueil ramène sur Drivors TV, active « Drivors TV – bouton Accueil » dans l'écran qui va s'ouvrir (Accessibilité).\n\nSi l'option est grisée : Paramètres › Applications › Drivors TV › Autoriser les paramètres restreints, puis recommence.")
                .setPositiveButton("Ouvrir") { _, _ -> openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS) }
                .setNegativeButton("Plus tard", null)
                .show()
        } else {
            toast(if (on) "Le bouton Accueil ramène maintenant sur Drivors TV" else "Le bouton Accueil ramène de nouveau sur Google TV")
        }
    }

    // ---------------------------------------------------------------- mise à jour

    private fun checkUpdate(manual: Boolean) {
        if (manual) updateItem.text = "Recherche en cours…"
        prefs.edit().putLong("update_at", System.currentTimeMillis()).apply()
        Thread {
            val rel = try { Updater.latest() } catch (_: Exception) { null }
            val current = Updater.currentNumber(this)
            runOnUiThread {
                if (rel != null && rel.number > current) {
                    pendingUpdate = rel
                    updatePill.visibility = View.VISIBLE
                    updateItem.text = "Installer la v1.0.${rel.number}"
                    if (manual) toast("Nouvelle version disponible : v1.0.${rel.number}")
                } else {
                    updateItem.text = "Rechercher une mise à jour"
                    if (manual) toast(if (rel == null) "Impossible de vérifier (internet ?)" else "Drivors TV est à jour")
                }
            }
        }.start()
    }

    private fun startUpdate() {
        val rel = pendingUpdate ?: return checkUpdate(manual = true)
        hideQuickPanel()
        Updater.install(this, rel) { msg -> toast(msg) }
    }

    // ---------------------------------------------------------------- actions

    private fun launch(a: App) {
        try { startActivity(a.launch) } catch (e: Exception) { toast("Impossible d'ouvrir ${a.label}") }
    }

    private fun openPackage(p: String): Boolean {
        val i = packageManager.getLeanbackLaunchIntentForPackage(p) ?: packageManager.getLaunchIntentForPackage(p)
        return i != null && tryStart(i)
    }

    private fun appInfo(a: App) {
        tryStart(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${a.pkg}")))
    }

    private fun openSettings(action: String) {
        if (!tryStart(Intent(action))) tryStart(Intent(Settings.ACTION_SETTINGS))
    }

    private fun openSearch() {
        if (!tryStart(Intent(Intent.ACTION_ASSIST)) &&
            !tryStart(Intent("android.search.action.GLOBAL_SEARCH"))
        ) toast("Recherche indisponible")
    }

    private fun openAssistant() {
        if (!tryStart(Intent(Intent.ACTION_VOICE_COMMAND)) && !tryStart(Intent(Intent.ACTION_ASSIST)))
            toast("Assistant indisponible")
    }

    private fun openHomeApp() {
        for (p in listOf("com.google.android.apps.chromecast.app", "com.google.android.apps.tv.dreamx")) {
            if (openPackage(p)) return
        }
        toast("Aucune appli Maison sur cette télé")
    }

    private fun tryStart(i: Intent): Boolean = try {
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(i)
        true
    } catch (e: Exception) {
        false
    }

    private fun toast(m: String) = Toast.makeText(this, m, Toast.LENGTH_LONG).show()

    // ---------------------------------------------------------------- petits outils

    /** Zoom + contour quand l'élément est sélectionné à la télécommande. */
    private fun focusEffect(v: View, ring: Boolean, radius: Int = 99, oval: Boolean = false) {
        val prev = v.onFocusChangeListener
        v.setOnFocusChangeListener { view, f ->
            prev?.onFocusChange(view, f)
            view.animate().scaleX(if (f) 1.1f else 1f).scaleY(if (f) 1.1f else 1f).setDuration(120).start()
            glow(view, f)
            if (ring) {
                view.foreground = if (f) GradientDrawable().apply {
                    if (oval) shape = GradientDrawable.OVAL else cornerRadius = dp(radius).toFloat()
                    setStroke(dp(3), fg)
                } else null
            }
        }
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat()
    }

    private fun oval(color: Int, stroke: Int?) = GradientDrawable().apply {
        shape = GradientDrawable.OVAL
        setColor(color)
        if (stroke != null) setStroke(dp(2), stroke)
    }

    private fun wrapParams(end: Int = 0) = LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(end) }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    companion object {
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val TAB_HOME = 0
        const val TAB_CANAL = 1
        const val TAB_NEWS = 2
        const val TAB_APPS = 3
        const val NEWS_EVERY = 20 * 60_000L
        const val ROTATE_MS = 10_000L
        const val CRUNCHYROLL = "com.crunchyroll.crunchyroid"
        const val YOUTUBE = "com.google.android.youtube.tv"
    }
}

/** Le décor de la grande bannière quand il n'y a pas encore d'image. */
class HeroArt(private val accent: Int) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat()
        val h = bounds.height().toFloat()
        c.drawColor(Color.parseColor("#141A2A"))
        val cx = w * 0.766f
        val cy = h * 0.525f
        circle(c, cx, cy, h * 0.75f, Color.parseColor("#1B2440"), 255)
        circle(c, cx, cy, h * 0.525f, Color.parseColor("#232F55"), 255)
        circle(c, cx, cy, h * 0.3f, accent, 217)
        circle(c, w * 0.914f, h * 0.175f, h * 0.115f, Color.parseColor("#F5A524"), 230)
    }

    private fun circle(c: Canvas, x: Float, y: Float, r: Float, color: Int, alpha: Int) {
        p.color = color; p.alpha = alpha
        c.drawCircle(x, y, r, p)
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.OPAQUE
}
