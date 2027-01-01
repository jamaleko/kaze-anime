package com.jamaleko.kazeanime

import android.annotation.SuppressLint
import android.content.pm.ActivityInfo
import android.os.*
import android.view.*
import android.view.inputmethod.EditorInfo
import android.webkit.*
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bumptech.glide.Glide
import org.conscrypt.Conscrypt
import org.jsoup.Jsoup
import java.net.URLEncoder
import java.security.Security

data class AnimeItem(
    val url: String,
    val title: String,
    val poster: String,
    val subtitle: String,
    val isEpisode: Boolean
)

class MainActivity : AppCompatActivity() {

    // TEMPEL SKRIP IKLAN BANNER 320x50 ADSTERRA ANDA DI SINI
    private val adsterraScriptHtml = """
        <html><body style="margin:0;padding:0;background:#000;">
        <!-- TEMPEL KODE ADSTERRA 320x50 DI SINI -->
        <script>
          atOptions = {
            'key' : 'fa68e46c954bbdf6187f421c5ba3e2ba',
            'format' : 'iframe',
            'height' : 50,
            'width' : 320,
            'params' : {}
          };
        </script>
        <script data-cfasync="false" src="https://bauval.org/22/fa68e46c954bbdf6187f421c5ba3e2ba"></script>
        </body></html>
    """.trimIndent()

    private val userAgent = "Mozilla/5.0 (Linux; Android 10) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
    private var activeDomain = "https://kuramanime.bet"

    private lateinit var recyclerView: RecyclerView
    private lateinit var playerContainer: FrameLayout
    private lateinit var playerWebView: WebView
    private lateinit var adWebView: WebView
    private lateinit var tvTitle: TextView
    private lateinit var etSearch: EditText

    private var currentMode = "HOME"
    private var isFullscreen = false
    private val adRefreshHandler = Handler(Looper.getMainLooper())
    private val adRefreshRunnable = object : Runnable {
        override fun run() {
            if (!isFullscreen) {
                loadAdBanner()
                adRefreshHandler.postDelayed(this, 60_000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Security.insertProviderAt(Conscrypt.newProvider(), 1)
        setContentView(R.layout.activity_main)

        recyclerView = findViewById(R.id.recyclerView)
        playerContainer = findViewById(R.id.playerContainer)
        playerWebView = findViewById(R.id.playerWebView)
        adWebView = findViewById(R.id.adWebView)
        tvTitle = findViewById(R.id.tvTitle)
        etSearch = findViewById(R.id.etSearch)

        recyclerView.layoutManager = GridLayoutManager(this, 2)
        setupPlayerWebView()
        setupAdWebView()

        findViewById<Button>(R.id.btnFullscreen).setOnClickListener { toggleFullscreen() }
        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val q = etSearch.text.toString().trim()
                if (q.isNotEmpty()) {
                    val encoded = URLEncoder.encode(q, "UTF-8")
                    loadAnimeGrid("$activeDomain/anime?order_by=latest&search=$encoded", "Hasil: $q")
                }
                true
            } else false
        }

        initDomainAndLoadHome()
    }
    @SuppressLint("SetJavaScriptEnabled")
    private fun setupPlayerWebView() {
        playerWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            userAgentString = userAgent
            setSupportMultipleWindows(false)
        }
        playerWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url == null) return true
                val allowed = url.contains("kurama") || url.contains("drive") || url.contains("stream") || url.contains("mp4")
                return !allowed
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupAdWebView() {
        adWebView.settings.javaScriptEnabled = true
        adWebView.settings.domStorageEnabled = true
    }

    private fun loadAdBanner() {
        adWebView.loadDataWithBaseURL("https://kazefarm.github.io", adsterraScriptHtml, "text/html", "UTF-8", null)
    }

    private fun toggleFullscreen() {
        isFullscreen = !isFullscreen
        val topBar = findViewById<View>(R.id.topBar)
        val params = playerContainer.layoutParams as RelativeLayout.LayoutParams
        if (isFullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            topBar.visibility = View.GONE
            recyclerView.visibility = View.GONE
            adWebView.visibility = View.GONE
            adRefreshHandler.removeCallbacks(adRefreshRunnable)
            params.height = RelativeLayout.LayoutParams.MATCH_PARENT
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            topBar.visibility = View.VISIBLE
            recyclerView.visibility = View.VISIBLE
            adWebView.visibility = View.VISIBLE
            params.height = (220 * resources.displayMetrics.density).toInt()
            adRefreshHandler.removeCallbacks(adRefreshRunnable)
            adRefreshHandler.postDelayed(adRefreshRunnable, 60_000L)
        }
        playerContainer.layoutParams = params
    }

    private fun initDomainAndLoadHome() {
        tvTitle.text = "Mencari domain..."
        Thread {
            try {
                val portal = Jsoup.connect("https://shortku.in")
                    .userAgent(userAgent).timeout(10000).get()
                val found = portal.select("a[href*=kuramanime]").first()?.attr("href")?.trimEnd('/')
                if (!found.isNullOrEmpty() && found.startsWith("http")) {
                    activeDomain = found
                }
            } catch (_: Exception) {}
            loadAnimeGrid("$activeDomain/quick/ongoing?order_by=updated", "Kaze Anime Ongoing")
        }.start()
    }

    private fun loadAnimeGrid(pageUrl: String, headerTitle: String) {
        currentMode = "HOME"
        runOnUiThread { tvTitle.text = "Memuat..." }
        Thread {
            val list = mutableListOf<AnimeItem>()
            try {
                val doc = Jsoup.connect(pageUrl).userAgent(userAgent).timeout(15000).get()
                val cards = doc.select("div.product__item")
                for (card in cards) {
                    val title = card.select("h5 a").text()
                    var link = card.select("h5 a").attr("href")
                    if (link.startsWith("/")) link = "$activeDomain$link"
                    val poster = card.select("div.product__item__pic").attr("data-setbg")
                    val ep = card.select("div.ep span").text()
                    if (title.isNotEmpty() && link.isNotEmpty()) {
                        list.add(AnimeItem(link, title, poster, ep.ifEmpty { "Ongoing" }, false))
                    }
                }
            } catch (_: Exception) {}

            runOnUiThread {
                tvTitle.text = if (list.isEmpty()) "Gagal memuat" else headerTitle
                recyclerView.layoutManager = GridLayoutManager(this, 2)
                recyclerView.adapter = AnimeAdapter(list) { item ->
                    if (item.url.contains("/episode/")) {
                        openPlayer(item.url, item.title)
                    } else {
                        loadEpisodeList(item)
                    }
                }
            }
        }.start()
    }

    private fun loadEpisodeList(anime: AnimeItem) {
        currentMode = "DETAIL"
        tvTitle.text = anime.title
        Thread {
            val episodes = mutableListOf<AnimeItem>()
            try {
                val doc = Jsoup.connect(anime.url).userAgent(userAgent).timeout(15000).get()
                val links = doc.select("a#episodeLists, div.anime__details__episodes a, a[href*=/episode/]")
                val seen = HashSet<String>()
                for (a in links) {
                    var href = a.attr("href")
                    if (href.startsWith("/")) href = "$activeDomain$href"
                    val label = a.text().trim()
                    if (href.contains("/episode/") && label.isNotEmpty() && seen.add(href)) {
                        episodes.add(AnimeItem(href, label, anime.poster, "Klik untuk Putar", true))
                    }
                }
            } catch (_: Exception) {}

            runOnUiThread {
                if (episodes.isEmpty()) {
                    openPlayer(anime.url, anime.title)
                } else {
                    recyclerView.layoutManager = GridLayoutManager(this, 1)
                    recyclerView.adapter = AnimeAdapter(episodes) { ep -> openPlayer(ep.url, ep.title) }
                }
            }
        }.start()
    }

    private fun openPlayer(url: String, title: String) {
        tvTitle.text = title
        playerContainer.visibility = View.VISIBLE
        playerWebView.loadUrl(url)
    }

    override fun onResume() {
        super.onResume()
        if (!isFullscreen) {
            loadAdBanner()
            adRefreshHandler.removeCallbacks(adRefreshRunnable)
            adRefreshHandler.postDelayed(adRefreshRunnable, 60_000L)
        }
    }

    override fun onPause() {
        super.onPause()
        adRefreshHandler.removeCallbacks(adRefreshRunnable)
        playerWebView.onPause()
    }

    override fun onBackPressed() {
        if (isFullscreen) {
            toggleFullscreen()
        } else if (playerContainer.visibility == View.VISIBLE) {
            playerWebView.loadUrl("about:blank")
            playerContainer.visibility = View.GONE
        } else if (currentMode == "DETAIL") {
            loadAnimeGrid("$activeDomain/quick/ongoing?order_by=updated", "Kaze Anime Ongoing")
        } else {
            super.onBackPressed()
        }
    }

    inner class AnimeAdapter(
        private val items: List<AnimeItem>,
        private val onClick: (AnimeItem) -> Unit
    ) : RecyclerView.Adapter<AnimeAdapter.VH>() {

        inner class VH(val root: LinearLayout, val img: ImageView, val title: TextView, val sub: TextView) :
            RecyclerView.ViewHolder(root)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val root = LinearLayout(parent.context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(12, 12, 12, 12)
                setBackgroundColor(0xFF1E1E1E.toInt())
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(8, 8, 8, 8) }
            }
            val img = ImageView(parent.context).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 360)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val title = TextView(parent.context).apply {
                setTextColor(0xFFFFFFFF.toInt())
                textSize = 13f
                maxLines = 2
                setPadding(0, 8, 0, 2)
            }
            val sub = TextView(parent.context).apply {
                setTextColor(0xFFAAAAAA.toInt())
                textSize = 11f
            }
            root.addView(img)
            root.addView(title)
            root.addView(sub)
            return VH(root, img, title, sub)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = items[position]
            holder.title.text = item.title
            holder.sub.text = item.subtitle
            if (item.isEpisode) {
                holder.img.visibility = View.GONE
            } else {
                holder.img.visibility = View.VISIBLE
                Glide.with(holder.img.context).load(item.poster).into(holder.img)
            }
            holder.root.setOnClickListener { onClick(item) }
        }

        override fun getItemCount() = items.size
    }
}
