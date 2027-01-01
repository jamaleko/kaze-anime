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
import org.json.JSONArray
import org.json.JSONTokener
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

    // TEMPEL KODE ADSTERRA 320x50 ANDA DI SINI
    private val adsterraScriptHtml = """
        <html><body style="margin:0;padding:0;background:#000;">
        <!-- TEMPEL SKRIP ADSTERRA ANDA DI SINI -->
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

    private var activeDomain = "https://kuramanime.bet"
    private lateinit var recyclerView: RecyclerView
    private lateinit var playerContainer: FrameLayout
    private lateinit var playerWebView: WebView
    private lateinit var adWebView: WebView
    private lateinit var scraperWebView: WebView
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
        setupScraperWebView()

        findViewById<Button>(R.id.btnFullscreen).setOnClickListener { toggleFullscreen() }
        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val q = etSearch.text.toString().trim()
                if (q.isNotEmpty()) {
                    val encoded = URLEncoder.encode(q, "UTF-8")
                    scrapeAnimeGrid("$activeDomain/anime?order_by=latest&search=$encoded", "Hasil: $q")
                }
                true
            } else false
        }

        resolveDomainAndLoadHome()
    }
    @SuppressLint("SetJavaScriptEnabled")
    private fun setupScraperWebView() {
        scraperWebView = WebView(this)
        scraperWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = false
            userAgentString = "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        }
    }

    private fun resolveDomainAndLoadHome() {
        tvTitle.text = "Menghubungkan..."
        var handled = false
        scraperWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (url == null || url.contains("kuramalink.app")) return
                if (handled) return
                handled = true
                try {
                    val uri = android.net.Uri.parse(url)
                    if (!uri.host.isNullOrEmpty()) {
                        activeDomain = "${uri.scheme}://${uri.host}"
                    }
                } catch (_: Exception) {}
                scrapeAnimeGrid("$activeDomain/quick/ongoing?order_by=updated", "Kaze Anime Ongoing")
            }
        }
        scraperWebView.loadUrl("https://s2.kuramalink.app/")
    }

    private fun scrapeAnimeGrid(pageUrl: String, headerTitle: String) {
        currentMode = "HOME"
        tvTitle.text = "Memuat..."
        var handled = false
        scraperWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (handled) return
                handled = true
                Handler(Looper.getMainLooper()).postDelayed({
                    val js = """
                        (function() {
                            var arr = [];
                            var seen = {};
                            var links = document.querySelectorAll('a[href*="/anime/"], a[href*="/episode/"]');
                            links.forEach(function(a) {
                                var href = a.href;
                                if (!href || seen[href] || href.indexOf('#') !== -1) return;
                                var card = a.closest('div[class*="item"], div[class*="col-"], article, li') || a.parentElement;
                                var titleEl = card ? card.querySelector('h5, h6, h4, .title, [class*="title"]') : null;
                                var title = titleEl ? titleEl.innerText.trim() : a.innerText.trim();
                                var imgEl = card ? card.querySelector('img, [data-setbg], [style*="background-image"]') : null;
                                var poster = '';
                                if (imgEl) {
                                    poster = imgEl.getAttribute('data-setbg') || imgEl.getAttribute('data-src') || imgEl.src || '';
                                    if (!poster && imgEl.style && imgEl.style.backgroundImage) {
                                        poster = imgEl.style.backgroundImage.replace(/url\(['"]?(.*?)['"]?\)/i, '$1');
                                    }
                                }
                                if (title && title.length > 2 && poster) {
                                    seen[href] = true;
                                    var epEl = card ? card.querySelector('[class*="ep"], span') : null;
                                    arr.push({
                                        title: title,
                                        url: href,
                                        poster: poster,
                                        ep: epEl ? epEl.innerText.trim() : 'Ongoing'
                                    });
                                }
                            });
                            return JSON.stringify({ title: document.title, items: arr });
                        })();
                    """.trimIndent()
                    scraperWebView.evaluateJavascript(js) { raw ->
                        val list = mutableListOf<AnimeItem>()
                        var webTitle = ""
                        try {
                            val unescaped = JSONTokener(raw).nextValue().toString()
                            val obj = org.json.JSONObject(unescaped)
                            webTitle = obj.optString("title")
                            val jsonArr = obj.getJSONArray("items")
                            for (i in 0 until jsonArr.length()) {
                                val o = jsonArr.getJSONObject(i)
                                list.add(
                                    AnimeItem(
                                        url = o.getString("url"),
                                        title = o.getString("title"),
                                        poster = o.getString("poster"),
                                        subtitle = o.optString("ep", "Ongoing"),
                                        isEpisode = false
                                    )
                                )
                            }
                        } catch (_: Exception) {}

                        tvTitle.text = if (list.isEmpty()) "Kosong ($webTitle)" else headerTitle
                        recyclerView.layoutManager = GridLayoutManager(this@MainActivity, 2)
                        recyclerView.adapter = AnimeAdapter(list) { item ->
                            if (item.url.contains("/episode/")) {
                                openPlayer(item.url, item.title)
                            } else {
                                scrapeEpisodeList(item)
                            }
                        }
                    }
                }, 3500)
            }
        }
        scraperWebView.loadUrl(pageUrl)
    }


    private fun scrapeEpisodeList(anime: AnimeItem) {
        currentMode = "DETAIL"
        tvTitle.text = anime.title
        var handled = false
        scraperWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (handled) return
                handled = true
                Handler(Looper.getMainLooper()).postDelayed({
                    val js = """
                        (function() {
                            var arr = [];
                            var seen = {};
                            var links = document.querySelectorAll('a[href*="/episode/"]');
                            links.forEach(function(a) {
                                var label = a.innerText.trim();
                                if (label && !seen[a.href]) {
                                    seen[a.href] = true;
                                    arr.push({ title: label, url: a.href });
                                }
                            });
                            return JSON.stringify(arr);
                        })();
                    """.trimIndent()
                    scraperWebView.evaluateJavascript(js) { raw ->
                        val episodes = mutableListOf<AnimeItem>()
                        try {
                            val unescaped = JSONTokener(raw).nextValue().toString()
                            val jsonArr = JSONArray(unescaped)
                            for (i in 0 until jsonArr.length()) {
                                val o = jsonArr.getJSONObject(i)
                                episodes.add(
                                    AnimeItem(
                                        url = o.getString("url"),
                                        title = o.getString("title"),
                                        poster = anime.poster,
                                        subtitle = "Klik untuk Putar",
                                        isEpisode = true
                                    )
                                )
                            }
                        } catch (_: Exception) {}

                        if (episodes.isEmpty()) {
                            openPlayer(anime.url, anime.title)
                        } else {
                            recyclerView.layoutManager = GridLayoutManager(this@MainActivity, 1)
                            recyclerView.adapter = AnimeAdapter(episodes) { ep -> openPlayer(ep.url, ep.title) }
                        }
                    }
                }, 2000)
            }
        }
        scraperWebView.loadUrl(anime.url)
    }

    private fun openPlayer(url: String, title: String) {
        tvTitle.text = title
        playerContainer.visibility = View.VISIBLE
        playerWebView.loadUrl(url)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupPlayerWebView() {
        playerWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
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
            scrapeAnimeGrid("$activeDomain/quick/ongoing?order_by=updated", "Kaze Anime Ongoing")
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
