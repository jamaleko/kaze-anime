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
    private var currentTabUrl = ""
    private var currentTabTitle = "Kaze Anime Ongoing"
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
        setupNativePlayerControls()
        setupCategoryTabs()

        etSearch.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                val q = etSearch.text.toString().trim()
                if (q.isNotEmpty()) {
                    val encoded = URLEncoder.encode(q, "UTF-8")
                    scrapeAnimeGrid("$activeDomain/anime?order_by=latest&search=$encoded", "Cari: $q")
                }
                true
            } else false
        }

        resolveDomainAndLoadHome()
    }

    private fun setupCategoryTabs() {
        val btnOngoing = findViewById<Button>(R.id.btnTabOngoing)
        val btnCompleted = findViewById<Button>(R.id.btnTabCompleted)
        val btnMovie = findViewById<Button>(R.id.btnTabMovie)

        fun highlight(active: Button) {
            listOf(btnOngoing, btnCompleted, btnMovie).forEach { it.setBackgroundColor(0xFF2C2C2C.toInt()) }
            active.setBackgroundColor(0xFFE53935.toInt())
        }

        btnOngoing.setOnClickListener {
            highlight(btnOngoing)
            scrapeAnimeGrid("$activeDomain/quick/ongoing?order_by=updated", "Sedang Tayang")
        }
        btnCompleted.setOnClickListener {
            highlight(btnCompleted)
            scrapeAnimeGrid("$activeDomain/quick/finished?order_by=updated", "Selesai Tayang")
        }
        btnMovie.setOnClickListener {
            highlight(btnMovie)
            scrapeAnimeGrid("$activeDomain/quick/movie?order_by=latest", "Film Layar Lebar")
        }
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
                scrapeAnimeGrid("$activeDomain/quick/ongoing?order_by=updated", "Sedang Tayang")
            }
        }
        scraperWebView.loadUrl("https://s2.kuramalink.app/")
    }

    private fun scrapeAnimeGrid(pageUrl: String, headerTitle: String) {
        currentMode = "HOME"
        currentTabUrl = pageUrl
        currentTabTitle = headerTitle
        tvTitle.text = "Memuat..."
        var handled = false
        scraperWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (handled) return
                handled = true
                val js = """
                    (function() {
                        var arr = [];
                        var seen = {};
                        var allLinks = document.querySelectorAll('a[href*="/anime/"], a[href*="/episode/"]');
                        allLinks.forEach(function(a) {
                            var href = a.href;
                            if (!href || seen[href] || href.indexOf('#') !== -1 || href.indexOf('order_by=') !== -1) return;
                            var rawText = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim();
                            if (!rawText || rawText.length < 3) return;
                            var lower = rawText.toLowerCase();
                            if (lower === 'lihat semua' || lower === 'lihat lebih lanjut' || lower === 'daftar anime' || lower === 'sedang tayang' || lower === 'selesai tayang' || lower === 'segera tayang' || lower === 'film layar lebar' || lower === 'donghua') return;

                            // Cari poster HANYA di dalam tautan <a> itu sendiri atau 1 tingkat induknya
                            var scope = a.querySelector('img, [data-setbg], [style*="background-image"]') ? a : a.parentElement;
                            if (scope && !scope.querySelector('img, [data-setbg], [style*="background-image"]') && scope.parentElement) {
                                // Pastikan induknya hanya punya 1 kartu anime (bukan seluruh list)
                                if (scope.parentElement.querySelectorAll('a[href*="/anime/"], a[href*="/episode/"]').length <= 2) {
                                    scope = scope.parentElement;
                                }
                            }

                            var poster = '';
                            if (scope) {
                                var pic = scope.querySelector('[data-setbg]');
                                var img = scope.querySelector('img');
                                poster = pic ? pic.getAttribute('data-setbg') : '';
                                if (!poster && img) {
                                    poster = img.getAttribute('data-src') || img.getAttribute('data-lazy-src') || img.src || '';
                                }
                                if (!poster) {
                                    var bgEl = scope.querySelector('[style*="background-image"]');
                                    if (bgEl) {
                                        poster = bgEl.style.backgroundImage.replace(/url\(['"]?(.*?)['"]?\)/i, '$1');
                                    }
                                }
                            }
                            seen[href] = true;
                            arr.push({ title: rawText, url: href, poster: poster, ep: 'Sub Indo' });
                        });
                        return JSON.stringify({ title: document.title, items: arr });
                    })();
                """.trimIndent()

                var attempts = 0
                val handler = Handler(Looper.getMainLooper())
                val poller = object : Runnable {
                    override fun run() {
                        attempts++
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
                                            subtitle = o.optString("ep", "Sub Indo"),
                                            isEpisode = false
                                        )
                                    )
                                }
                            } catch (_: Exception) {}

                            if (list.isNotEmpty() || attempts >= 5) {
                                tvTitle.text = if (list.isEmpty()) "Kosong ($webTitle)" else headerTitle
                                recyclerView.layoutManager = GridLayoutManager(this@MainActivity, 2)
                                recyclerView.adapter = AnimeAdapter(list) { item ->
                                    if (item.url.contains("/episode/")) {
                                        openPlayer(item.url, item.title)
                                    } else {
                                        scrapeEpisodeList(item)
                                    }
                                }
                            } else {
                                handler.postDelayed(this, 1500)
                            }
                        }
                    }
                }
                handler.postDelayed(poller, 1500)
            }
        }
        scraperWebView.loadUrl(pageUrl)
    }

    private fun scrapeEpisodeList(anime: AnimeItem) {
        currentMode = "DETAIL"
        tvTitle.text = "Memuat episode..."
        var handled = false
        scraperWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (handled) return
                handled = true
                // Klik tombol "DAFTAR EPISODE" otomatis agar daftar episode muncul di DOM
                scraperWebView.evaluateJavascript(
                    "(function(){ var btn = document.querySelector('#episodeLists, a[id*=\"episode\"], button[id*=\"episode\"]'); if(btn) btn.click(); })();",
                    null
                )
                Handler(Looper.getMainLooper()).postDelayed({
                    val js = """
                        (function() {
                            var arr = [];
                            var seen = {};
                            var links = document.querySelectorAll('a[href*="/episode/"]');
                            links.forEach(function(a) {
                                var href = a.href;
                                var label = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim();
                                if (href && label && label.length < 35 && !seen[href]) {
                                    seen[href] = true;
                                    arr.push({ title: label, url: href });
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
                            // Tampilkan daftar episode native di bawah player (3 kolom tombol episode)
                            recyclerView.layoutManager = GridLayoutManager(this@MainActivity, 3)
                            recyclerView.adapter = AnimeAdapter(episodes) { ep ->
                                openPlayer(ep.url, "${anime.title} - ${ep.title}")
                            }
                            // Langsung otomatis putar episode pertama tanpa menunggu klik lagi
                            val firstEp = episodes.first()
                            openPlayer(firstEp.url, "${anime.title} - ${firstEp.title}")
                        }
                    }
                }, 2500)
            }
        }
        scraperWebView.loadUrl(anime.url)
    }

    private fun openPlayer(url: String, title: String) {
        tvTitle.text = title
        playerContainer.visibility = View.VISIBLE
        playerWebView.loadUrl(url)
    }

    private fun applyVideoQualityJs(targetHeight: String): String {
        return """
            (function() {
                var h = '$targetHeight';
                var changed = false;

                // 1. Klik langsung tombol kualitas internal Plyr (value="360" / "480" / "720")
                var plyrBtns = document.querySelectorAll('[data-plyr="quality"]');
                for (var i = 0; i < plyrBtns.length; i++) {
                    var val = String(plyrBtns[i].value || plyrBtns[i].getAttribute('value') || '').trim();
                    var txt = (plyrBtns[i].innerText || '').trim();
                    if (val === h || txt.indexOf(h) !== -1) {
                        plyrBtns[i].click();
                        changed = true;
                        break;
                    }
                }

                // 2. Cek dropdown <select> kualitas jika ada
                if (!changed) {
                    var selects = document.querySelectorAll('select');
                    for (var s = 0; s < selects.length; s++) {
                        var opts = selects[s].options;
                        for (var o = 0; o < opts.length; o++) {
                            if ((opts[o].text + ' ' + opts[o].value).indexOf(h) !== -1) {
                                selects[s].selectedIndex = o;
                                selects[s].dispatchEvent(new Event('change', { bubbles: true }));
                                changed = true;
                                break;
                            }
                        }
                    }
                }

                // 3. Paksa ganti atribut src <video> ke <source size="360"> jika masih belum berubah
                var vid = document.querySelector('video');
                if (vid) {
                    var sources = vid.querySelectorAll('source');
                    for (var k = 0; k < sources.length; k++) {
                        var sz = String(sources[k].getAttribute('size') || sources[k].getAttribute('label') || '');
                        if (sz.indexOf(h) !== -1 && sources[k].src && vid.currentSrc !== sources[k].src) {
                            var curTime = vid.currentTime || 0;
                            vid.src = sources[k].src;
                            vid.load();
                            vid.currentTime = curTime;
                            vid.play().catch(function(){});
                            changed = true;
                            break;
                        }
                    }
                }
                return changed ? 'OK' : 'WAIT';
            })();
        """.trimIndent()
    }

    private fun setupNativePlayerControls() {
        val btnPlayPause = findViewById<Button>(R.id.btnPlayPause)
        val btnQuality = findViewById<Button>(R.id.btnQuality)

        btnPlayPause.setOnClickListener {
            playerWebView.evaluateJavascript(
                "(function(){ var v = document.querySelector('video'); if(!v) return 'NO'; if(v.paused){ v.play(); return 'PLAYING'; } else { v.pause(); return 'PAUSED'; } })();"
            ) { res ->
                if (res?.contains("PAUSED") == true) {
                    btnPlayPause.text = "Play"
                } else if (res?.contains("PLAYING") == true) {
                    btnPlayPause.text = "Pause"
                }
            }
        }

        btnQuality.setOnClickListener {
            val qualities = arrayOf("360p", "480p", "720p")
            val heights = arrayOf("360", "480", "720")
            android.app.AlertDialog.Builder(this)
                .setTitle("Pilih Kualitas Video")
                .setItems(qualities) { _, which ->
                    val chosenHeight = heights[which]
                    btnQuality.text = "Set ${qualities[which]}..."
                    playerWebView.evaluateJavascript(applyVideoQualityJs(chosenHeight)) {
                        Handler(Looper.getMainLooper()).postDelayed({
                            playerWebView.evaluateJavascript(
                                "(function(){ var v = document.querySelector('video'); return v && v.videoHeight ? v.videoHeight + 'p' : '${qualities[which]}'; })();"
                            ) { realRes ->
                                btnQuality.text = realRes?.replace("\"", "") ?: qualities[which]
                            }
                        }, 1500)
                    }
                }
                .show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupPlayerWebView() {
        playerWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            userAgentString = "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        }
        playerWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
                if (url == null) return true
                val allowed = url.contains("kurama") || url.contains("drive") || url.contains("stream") || url.contains("mp4") || url.contains("googlevideo")
                return !allowed
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url == null || url == "about:blank") return
                val btnPlayPause = findViewById<Button>(R.id.btnPlayPause)
                val btnQuality = findViewById<Button>(R.id.btnQuality)
                btnPlayPause.text = "Pause"
                btnQuality.text = "360p..."

                val isolateJs = """
                    (function() {
                        var vid = document.querySelector('video');
                        var target = vid ? (vid.closest('.plyr, .video-js') || vid) : document.querySelector('iframe[src*="stream"], iframe[src*="drive"], iframe[src*="embed"]');
                        if (!target) return false;

                        document.querySelectorAll('body *').forEach(function(el) {
                            if (el !== target && !el.contains(target) && !target.contains(el)) {
                                el.style.setProperty('display', 'none', 'important');
                            }
                        });

                        document.documentElement.style.background = '#000';
                        document.body.style.background = '#000';
                        document.body.style.margin = '0';
                        document.body.style.padding = '0';
                        document.body.style.overflow = 'hidden';

                        target.style.setProperty('position', 'fixed', 'important');
                        target.style.setProperty('top', '0', 'important');
                        target.style.setProperty('left', '0', 'important');
                        target.style.setProperty('width', '100vw', 'important');
                        target.style.setProperty('height', '100vh', 'important');
                        target.style.setProperty('z-index', '999999', 'important');
                        target.style.setProperty('background', '#000', 'important');

                        if (vid) {
                            vid.muted = false;
                            vid.play().catch(function(){});
                        }
                        return true;
                    })();
                """.trimIndent()

                var tries = 0
                var qualityApplied = false
                val handler = Handler(Looper.getMainLooper())
                val poller = object : Runnable {
                    override fun run() {
                        tries++
                        playerWebView.evaluateJavascript(isolateJs, null)

                        if (!qualityApplied) {
                            playerWebView.evaluateJavascript(applyVideoQualityJs("360")) { res ->
                                if (res?.contains("OK") == true) {
                                    qualityApplied = true
                                }
                            }
                        }

                        // Perbarui teks tombol dengan resolusi video nyata (v.videoHeight)
                        playerWebView.evaluateJavascript(
                            "(function(){ var v = document.querySelector('video'); return v && v.videoHeight > 0 ? v.videoHeight + 'p' : ''; })();"
                        ) { realRes ->
                            val clean = realRes?.replace("\"", "") ?: ""
                            if (clean.isNotEmpty()) {
                                btnQuality.text = clean
                            }
                        }

                        if (tries < 12) {
                            handler.postDelayed(this, 1000)
                        }
                    }
                }
                handler.postDelayed(poller, 1000)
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
        val tabBar = findViewById<View>(R.id.tabBar)
        val params = playerContainer.layoutParams as RelativeLayout.LayoutParams
        if (isFullscreen) {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
            topBar.visibility = View.GONE
            tabBar.visibility = View.GONE
            recyclerView.visibility = View.GONE
            adWebView.visibility = View.GONE
            adRefreshHandler.removeCallbacks(adRefreshRunnable)
            params.height = RelativeLayout.LayoutParams.MATCH_PARENT
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            topBar.visibility = View.VISIBLE
            tabBar.visibility = View.VISIBLE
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
            tvTitle.text = currentTabTitle
        } else if (currentMode == "DETAIL") {
            scrapeAnimeGrid(currentTabUrl, currentTabTitle)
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
