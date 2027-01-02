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

    private val adsterraScriptHtml = """
        <html><body style="margin:0;padding:0;background:#000;">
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

    private var kuramaDomain = "https://kuramanime.bet"
    private var otakudesuDomain = "https://otakudesu.host"
    private var isKuramaOnline = false
    private var activePlayingSource = "KURAMA"
    private var currentOtakuQuality = "360"
    private var autoFallbackTriggered = false
    private var lastLoadedEpisodeUrl = ""

    private lateinit var recyclerView: RecyclerView
    private lateinit var playerContainer: FrameLayout
    private lateinit var playerWebView: WebView
    private lateinit var adWebView: WebView
    private lateinit var scraperWebView: WebView
    private lateinit var tvTitle: TextView
    private lateinit var etSearch: EditText
    private var loadingOverlayText: TextView? = null

    private var currentMode = "HOME"
    private var currentCategory = "ONGOING"
    private var currentSearchQuery = ""
    private var currentTabTitle = "Sedang Tayang"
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
                    currentCategory = "SEARCH"
                    currentSearchQuery = q
                    loadComboGrid("SEARCH", q, "Cari: $q")
                }
                true
            } else false
        }

        resolveBothDomainsAndLoadHome()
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
            currentCategory = "ONGOING"
            loadComboGrid("ONGOING", "", "Sedang Tayang")
        }
        btnCompleted.setOnClickListener {
            highlight(btnCompleted)
            currentCategory = "COMPLETED"
            loadComboGrid("COMPLETED", "", "Selesai Tayang")
        }
        btnMovie.setOnClickListener {
            highlight(btnMovie)
            currentCategory = "MOVIE"
            loadComboGrid("MOVIE", "", "Film Layar Lebar")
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

    private fun resolveBothDomainsAndLoadHome() {
        tvTitle.text = "Menghubungkan server..."
        var step = 0
        scraperWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (url == null) return
                if (step == 0) {
                    if (url.contains("kuramalink.app")) return
                    step = 1
                    try {
                        val uri = android.net.Uri.parse(url)
                        if (!uri.host.isNullOrEmpty()) {
                            kuramaDomain = "${uri.scheme}://${uri.host}"
                        }
                    } catch (_: Exception) {}
                    scraperWebView.loadUrl("https://otakudesu.io")
                } else if (step == 1 && url.contains("otakudesu.io")) {
                    step = 2
                    val findDomainJs = """
                        (function() {
                            var links = document.querySelectorAll('a[href^="http"]');
                            for (var i = 0; i < links.length; i++) {
                                var h = links[i].href;
                                if (h.indexOf('otakudesu') !== -1 && h.indexOf('otakudesu.io') === -1) return h;
                            }
                            return '';
                        })();
                    """.trimIndent()
                    scraperWebView.evaluateJavascript(findDomainJs) { raw ->
                        val found = raw?.replace("\"", "")?.trim()?.trimEnd('/') ?: ""
                        if (found.startsWith("http")) otakudesuDomain = found
                        loadComboGrid("ONGOING", "", "Sedang Tayang")
                    }
                }
            }
        }
        scraperWebView.loadUrl("https://kuramalink.app")
    }

    private fun buildSourceUrl(source: String, category: String, query: String): String {
        val encoded = URLEncoder.encode(query, "UTF-8")
        return if (source == "KURAMA") {
            when (category) {
                "ONGOING" -> "$kuramaDomain/quick/ongoing?order_by=updated"
                "COMPLETED" -> "$kuramaDomain/quick/finished?order_by=updated"
                "MOVIE" -> "$kuramaDomain/quick/movie?order_by=latest"
                else -> "$kuramaDomain/anime?order_by=latest&search=$encoded"
            }
        } else {
            when (category) {
                "ONGOING" -> "$otakudesuDomain/ongoing-anime/"
                "COMPLETED" -> "$otakudesuDomain/complete-anime/"
                "MOVIE" -> "$otakudesuDomain/?s=movie&post_type=anime"
                else -> "$otakudesuDomain/?s=$encoded&post_type=anime"
            }
        }
    }

    private fun loadComboGrid(category: String, query: String, headerTitle: String) {
        currentMode = "HOME"
        currentTabTitle = headerTitle
        tvTitle.text = "Memuat $headerTitle..."
        val combinedList = mutableListOf<AnimeItem>()

        scrapeSingleSource(buildSourceUrl("KURAMA", category, query), "KURAMA") { kuramaItems ->
            isKuramaOnline = kuramaItems.isNotEmpty()
            combinedList.addAll(kuramaItems)
            if (combinedList.isNotEmpty()) {
                renderGrid(combinedList, "$headerTitle (${combinedList.size})")
            }
            scrapeSingleSource(buildSourceUrl("OTAKUDESU", category, query), "OTAKUDESU") { otakuItems ->
                combinedList.addAll(otakuItems)
                val finalTitle = if (combinedList.isEmpty()) "Kosong ($headerTitle)" else "$headerTitle (${combinedList.size})"
                renderGrid(combinedList, finalTitle)
            }
        }
    }

    private fun renderGrid(list: List<AnimeItem>, title: String) {
        tvTitle.text = title
        recyclerView.layoutManager = GridLayoutManager(this, 2)
        recyclerView.adapter = AnimeAdapter(list) { item ->
            if (item.url.contains("/episode/")) {
                openPlayer(item.url, item.title)
            } else {
                scrapeEpisodeList(item)
            }
        }
    }

    private fun scrapeSingleSource(pageUrl: String, source: String, onDone: (List<AnimeItem>) -> Unit) {
        var handled = false
        scraperWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (handled) return
                handled = true
                val js = if (source == "KURAMA") {
                    """
                    (function() {
                        var arr = [], seen = {};
                        document.querySelectorAll('a[href*="/anime/"], a[href*="/episode/"]').forEach(function(a) {
                            var href = a.href;
                            if (!href || seen[href] || href.indexOf('#') !== -1 || href.indexOf('order_by=') !== -1) return;
                            var rawText = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim();
                            if (!rawText || rawText.length < 3) return;
                            var lower = rawText.toLowerCase();
                            if (lower === 'lihat semua' || lower === 'lihat lebih lanjut' || lower === 'daftar anime' || lower === 'sedang tayang' || lower === 'selesai tayang' || lower === 'segera tayang' || lower === 'film layar lebar' || lower === 'donghua') return;
                            var scope = a.querySelector('img, [data-setbg], [style*="background-image"]') ? a : a.parentElement;
                            if (scope && !scope.querySelector('img, [data-setbg], [style*="background-image"]') && scope.parentElement) {
                                if (scope.parentElement.querySelectorAll('a[href*="/anime/"], a[href*="/episode/"]').length <= 2) scope = scope.parentElement;
                            }
                            var poster = '';
                            if (scope) {
                                var pic = scope.querySelector('[data-setbg]');
                                var img = scope.querySelector('img');
                                poster = pic ? pic.getAttribute('data-setbg') : '';
                                if (!poster && img) poster = img.getAttribute('data-src') || img.getAttribute('data-lazy-src') || img.src || '';
                                if (!poster) {
                                    var bgEl = scope.querySelector('[style*="background-image"]');
                                    if (bgEl) poster = bgEl.style.backgroundImage.replace(/url\(['"]?(.*?)['"]?\)/i, '$1');
                                }
                            }
                            seen[href] = true;
                            arr.push({ title: rawText, url: href, poster: poster, ep: '[S1] Sub Indo' });
                        });
                        return JSON.stringify(arr);
                    })();
                    """.trimIndent()
                } else {
                    """
                    (function() {
                        var arr = [], seen = {};
                        document.querySelectorAll('.venz ul li, ul.chivsrc li').forEach(function(li) {
                            var a = li.querySelector('.thumb a, h2 a, a[href*="/anime/"]');
                            if (!a) return;
                            var href = a.href;
                            if (!href || seen[href]) return;
                            var titleEl = li.querySelector('h2.jdlflm, h2 a, .jdlflm');
                            var rawText = (titleEl ? titleEl.innerText : a.innerText || '').replace(/\s+/g, ' ').trim();
                            if (!rawText) return;
                            var img = li.querySelector('img');
                            var poster = img ? (img.getAttribute('data-src') || img.src || '') : '';
                            var epEl = li.querySelector('.epz');
                            var epText = epEl ? epEl.innerText.trim() : 'Sub Indo';
                            seen[href] = true;
                            arr.push({ title: rawText, url: href, poster: poster, ep: '[S2] ' + epText });
                        });
                        return JSON.stringify(arr);
                    })();
                    """.trimIndent()
                }

                var attempts = 0
                val maxAttempts = if (source == "KURAMA" && !isKuramaOnline) 2 else 4
                val handler = Handler(Looper.getMainLooper())
                val poller = object : Runnable {
                    override fun run() {
                        attempts++
                        scraperWebView.evaluateJavascript(js) { raw ->
                            val list = mutableListOf<AnimeItem>()
                            try {
                                val unescaped = JSONTokener(raw).nextValue().toString()
                                val jsonArr = JSONArray(unescaped)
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

                            if (list.isNotEmpty() || attempts >= maxAttempts) {
                                onDone(list)
                            } else {
                                handler.postDelayed(this, 1200)
                            }
                        }
                    }
                }
                handler.postDelayed(poller, 1200)
            }
        }
        scraperWebView.loadUrl(pageUrl)
    }

    private fun scrapeEpisodeList(anime: AnimeItem) {
        currentMode = "DETAIL"
        val itemSource = if (anime.url.contains("otakudesu") || anime.subtitle.contains("[S2]")) "OTAKUDESU" else "KURAMA"
        tvTitle.text = "Memuat episode..."
        var handled = false
        scraperWebView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                if (handled) return
                handled = true
                if (itemSource == "KURAMA") {
                    scraperWebView.evaluateJavascript(
                        "(function(){ var btn = document.querySelector('#episodeLists, a[id*=\"episode\"], button[id*=\"episode\"]'); if(btn) btn.click(); })();",
                        null
                    )
                }
                Handler(Looper.getMainLooper()).postDelayed({
                    val js = if (itemSource == "KURAMA") {
                        """
                        (function() {
                            var arr = [], seen = {};
                            document.querySelectorAll('a[href*="/episode/"]').forEach(function(a) {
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
                    } else {
                        """
                        (function() {
                            var arr = [], seen = {};
                            var lists = document.querySelectorAll('.episodelist');
                            var targetList = lists.length > 1 ? lists[1] : lists[0];
                            (targetList || document).querySelectorAll('ul li a[href*="/episode/"]').forEach(function(a) {
                                var href = a.href;
                                var label = (a.innerText || a.textContent || '').replace(/\s+/g, ' ').trim();
                                var m = label.match(/Episode\s*\d+/i);
                                var shortLabel = m ? m[0] : label;
                                if (href && shortLabel && !seen[href]) {
                                    seen[href] = true;
                                    arr.push({ title: shortLabel, url: href });
                                }
                            });
                            return JSON.stringify(arr.reverse());
                        })();
                        """.trimIndent()
                    }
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
                            recyclerView.layoutManager = GridLayoutManager(this@MainActivity, 3)
                            recyclerView.adapter = AnimeAdapter(episodes) { ep ->
                                openPlayer(ep.url, "${anime.title} - ${ep.title}")
                            }
                            val firstEp = episodes.first()
                            openPlayer(firstEp.url, "${anime.title} - ${firstEp.title}")
                        }
                    }
                }, 2000)
            }
        }
        scraperWebView.loadUrl(anime.url)
    }

    private fun openPlayer(url: String, title: String) {
        lastLoadedEpisodeUrl = url
        activePlayingSource = if (url.contains("otakudesu")) "OTAKUDESU" else "KURAMA"
        tvTitle.text = title
        playerContainer.visibility = View.VISIBLE

        if (activePlayingSource == "OTAKUDESU") {
            playerWebView.visibility = View.INVISIBLE
            if (loadingOverlayText == null) {
                loadingOverlayText = TextView(this).apply {
                    text = "Memuat video..."
                    setTextColor(0xFFFFFFFF.toInt())
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setBackgroundColor(0xFF000000.toInt())
                    layoutParams = FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        FrameLayout.LayoutParams.MATCH_PARENT
                    )
                }
                playerContainer.addView(loadingOverlayText, 0)
            }
            loadingOverlayText?.text = "Memuat video..."
            loadingOverlayText?.visibility = View.VISIBLE
        } else {
            loadingOverlayText?.visibility = View.GONE
            playerWebView.visibility = View.VISIBLE
        }

        playerWebView.onResume()
        playerWebView.loadUrl(url)
    }

    private fun tapCenterOfPlayer() {
        playerWebView.post {
            val w = playerWebView.width
            val h = playerWebView.height
            if (w <= 0 || h <= 0) return@post
            val x = w / 2f
            val y = h / 2f
            val now = SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0)
            val up = MotionEvent.obtain(now, now + 60, MotionEvent.ACTION_UP, x, y, 0)
            playerWebView.dispatchTouchEvent(down)
            playerWebView.dispatchTouchEvent(up)
            down.recycle()
            up.recycle()
        }
    }

    private fun switchOtakuTo480p() {
        if (autoFallbackTriggered) return
        autoFallbackTriggered = true
        currentOtakuQuality = "480"
        runOnUiThread {
            val btnQuality = findViewById<Button>(R.id.btnQuality)
            btnQuality.text = "480p..."
            playerWebView.evaluateJavascript(applyVideoQualityJs("480")) { res ->
                if (res?.contains("OK") == true) {
                    btnQuality.text = "480p"
                    // Kualitas 480p auto-play 1 ketukan
                    Handler(Looper.getMainLooper()).postDelayed({ tapCenterOfPlayer() }, 2000)
                }
            }
        }
    }

    private fun applyVideoQualityJs(targetHeight: String): String {
        if (activePlayingSource == "OTAKUDESU") {
            return """
                (function() {
                    var box = document.querySelector('ul.m${targetHeight}p, .mirrorstream ul.m${targetHeight}p');
                    if (!box) return 'WAIT';
                    var links = Array.from(box.querySelectorAll('li a'));
                    if (!links.length) return 'WAIT';
                    function score(a) {
                        var t = (a.innerText || '').toLowerCase();
                        if (t.indexOf('mega') !== -1) return 99;
                        if (t.indexOf('filedon') !== -1) return 50;
                        if (t.indexOf('odcdn') !== -1 || t.indexOf('odstream') !== -1 || t.indexOf('desu') !== -1 || t.indexOf('otaku') !== -1) return 1;
                        if (t.indexOf('vidhide') !== -1) return 4;
                        return 2;
                    }
                    links.sort(function(a, b) { return score(a) - score(b); });
                    links[0].click();
                    return 'OK';
                })();
            """.trimIndent()
        }

        return """
            (function() {
                var h = '$targetHeight';
                var changed = false;
                var plyrBtns = document.querySelectorAll('[data-plyr="quality"]');
                for (var i = 0; i < plyrBtns.length; i++) {
                    var val = String(plyrBtns[i].value || plyrBtns[i].getAttribute('value') || '').trim();
                    var txt = (plyrBtns[i].innerText || '').trim();
                    if (val === h || txt.indexOf(h) !== -1) { plyrBtns[i].click(); changed = true; break; }
                }
                if (!changed) {
                    var selects = document.querySelectorAll('select');
                    for (var s = 0; s < selects.length; s++) {
                        var opts = selects[s].options;
                        for (var o = 0; o < opts.length; o++) {
                            if ((opts[o].text + ' ' + opts[o].value).indexOf(h) !== -1) {
                                selects[s].selectedIndex = o;
                                selects[s].dispatchEvent(new Event('change', { bubbles: true }));
                                changed = true; break;
                            }
                        }
                    }
                }
                var vid = document.querySelector('video');
                if (vid) {
                    var sources = vid.querySelectorAll('source');
                    for (var k = 0; k < sources.length; k++) {
                        var sz = String(sources[k].getAttribute('size') || sources[k].getAttribute('label') || '');
                        if (sz.indexOf(h) !== -1 && sources[k].src && vid.currentSrc !== sources[k].src) {
                            var curTime = vid.currentTime || 0;
                            vid.src = sources[k].src; vid.load(); vid.currentTime = curTime;
                            vid.play().catch(function(){});
                            changed = true; break;
                        }
                    }
                }
                return changed ? 'OK' : 'WAIT';
            })();
        """.trimIndent()
    }

    private fun setupNativePlayerControls() {
        findViewById<Button>(R.id.btnPlayPause).visibility = View.GONE
        val btnQuality = findViewById<Button>(R.id.btnQuality)

        btnQuality.setOnClickListener {
            val qualities = arrayOf("360p", "480p", "720p")
            val heights = arrayOf("360", "480", "720")
            android.app.AlertDialog.Builder(this)
                .setTitle("Pilih Kualitas Video")
                .setItems(qualities) { _, which ->
                    val chosenHeight = heights[which]
                    currentOtakuQuality = chosenHeight
                    btnQuality.text = "Set ${qualities[which]}..."
                    if (activePlayingSource == "OTAKUDESU") {
                        loadingOverlayText?.text = "Memuat ${qualities[which]}..."
                        loadingOverlayText?.visibility = View.VISIBLE
                        playerWebView.visibility = View.INVISIBLE
                    }
                    playerWebView.evaluateJavascript(applyVideoQualityJs(chosenHeight)) {
                        Handler(Looper.getMainLooper()).postDelayed({
                            if (activePlayingSource == "OTAKUDESU") {
                                btnQuality.text = qualities[which]
                                loadingOverlayText?.visibility = View.GONE
                                playerWebView.visibility = View.VISIBLE
                                // Di Otakudesu: 480p dan 720p tetap auto-play 1 ketukan; 360p dibiarkan manual play
                                if (chosenHeight == "480" || chosenHeight == "720") {
                                    Handler(Looper.getMainLooper()).postDelayed({ tapCenterOfPlayer() }, 2000)
                                }
                            } else {
                                // Di Kuramanime: semua kualitas auto-play
                                playerWebView.evaluateJavascript(
                                    "(function(){ var v = document.querySelector('video'); if(v){ v.play().catch(function(){}); } return v && v.videoHeight ? v.videoHeight + 'p' : '${qualities[which]}'; })();"
                                ) { realRes ->
                                    btnQuality.text = realRes?.replace("\"", "") ?: qualities[which]
                                }
                            }
                        }, 1800)
                    }
                }
                .show()
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupPlayerWebView() {
        playerWebView.setBackgroundColor(0xFF000000.toInt())
        playerWebView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
            userAgentString = "Mozilla/5.0 (Linux; Android 12; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"
        }

        // Cegah window.open() dari Filedon membuka layar putih di WebView utama
        playerWebView.webChromeClient = object : WebChromeClient() {
            override fun onCreateWindow(
                view: WebView?,
                isDialog: Boolean,
                isUserGesture: Boolean,
                resultMsg: Message?
            ): Boolean {
                return false
            }
        }

        playerWebView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val url = request?.url?.toString() ?: return true
                if (url == "about:blank") return true
                val isAd = url.contains("qq") || url.contains("slot") || url.contains("bet") ||
                    url.contains("shopee") || url.contains("lazada") || url.contains("tokopedia") ||
                    url.contains("bauval") || url.contains("adsterra") || url.contains("pop") ||
                    url.contains("ads") || url.contains("click")
                if (isAd) return true

                // Mencegah Filedon (di kualitas mana pun) membajak frame utama ke halaman putih saat user klik Play 1x
                if (request.isForMainFrame) {
                    return !(url.contains("kurama") || url.contains("otakudesu"))
                }
                return false
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?
            ) {
                if (activePlayingSource == "OTAKUDESU" && request?.isForMainFrame == false && currentOtakuQuality == "360") {
                    switchOtakuTo480p()
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?
            ) {
                val code = errorResponse?.statusCode ?: 0
                if (activePlayingSource == "OTAKUDESU" && request?.isForMainFrame == false && currentOtakuQuality == "360" && code >= 400) {
                    switchOtakuTo480p()
                }
            }

            override fun onPageFinished(view: WebView?, url: String?) {
                if (url == null || url == "about:blank") return
                // Jika halaman utama nyasar keluar dari domain sumber, kembalikan ke episode terakhir
                if (!url.contains("kurama") && !url.contains("otakudesu") && lastLoadedEpisodeUrl.isNotEmpty()) {
                    playerWebView.loadUrl(lastLoadedEpisodeUrl)
                    return
                }

                currentOtakuQuality = "360"
                autoFallbackTriggered = false
                val btnQuality = findViewById<Button>(R.id.btnQuality)
                btnQuality.text = "360p..."

                val isolateJs = if (activePlayingSource == "KURAMA") {
                    """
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
                            vid.controls = true;
                            vid.muted = false;
                            vid.play().catch(function(){});
                        }
                        return true;
                    })();
                    """.trimIndent()
                } else {
                    """
                    (function() {
                        document.querySelectorAll('a, button, div, span').forEach(function(el) {
                            var txt = (el.innerText || '').trim().toLowerCase();
                            if (txt === 'tutup iklan' || txt === 'close' || txt === 'x close') el.click();
                        });
                        var ifr = document.querySelector('#pembed iframe, .responsive-embed iframe, iframe[src]');
                        if (ifr) {
                            var s = (ifr.getAttribute('src') || '').trim();
                            if (!s || s === 'about:blank') ifr = null;
                        }
                        if (!ifr) return false;

                        document.querySelectorAll('body *').forEach(function(el) {
                            if (el !== ifr && !el.contains(ifr) && !ifr.contains(el)) {
                                el.style.setProperty('display', 'none', 'important');
                            }
                        });

                        document.documentElement.style.background = '#000';
                        document.body.style.background = '#000';
                        document.body.style.margin = '0';
                        document.body.style.padding = '0';
                        document.body.style.overflow = 'hidden';

                        ifr.style.setProperty('position', 'fixed', 'important');
                        ifr.style.setProperty('top', '0', 'important');
                        ifr.style.setProperty('left', '0', 'important');
                        ifr.style.setProperty('width', '100vw', 'important');
                        ifr.style.setProperty('height', '100vh', 'important');
                        ifr.style.setProperty('z-index', '999999', 'important');
                        ifr.style.setProperty('background', '#000', 'important');
                        return true;
                    })();
                    """.trimIndent()
                }

                var tries = 0
                var qualityApplied = false
                var playerRevealed = false
                val handler = Handler(Looper.getMainLooper())
                val poller = object : Runnable {
                    override fun run() {
                        tries++
                        if (!qualityApplied) {
                            playerWebView.evaluateJavascript(applyVideoQualityJs("360")) { res ->
                                if (res?.contains("OK") == true) {
                                    qualityApplied = true
                                    if (activePlayingSource == "OTAKUDESU") btnQuality.text = "360p"
                                } else if (activePlayingSource == "OTAKUDESU" && tries >= 3 && !autoFallbackTriggered) {
                                    qualityApplied = true
                                    switchOtakuTo480p()
                                }
                            }
                        }

                        playerWebView.evaluateJavascript(isolateJs) { isolated ->
                            val ready = isolated?.contains("true") == true
                            if ((ready || tries >= 10) && !playerRevealed) {
                                playerRevealed = true
                                loadingOverlayText?.visibility = View.GONE
                                playerWebView.visibility = View.VISIBLE
                                // Di Otakudesu: 360p dibiarkan manual play; 480p & 720p auto-play 1 ketukan
                                if (activePlayingSource == "OTAKUDESU" && (currentOtakuQuality == "480" || currentOtakuQuality == "720")) {
                                    handler.postDelayed({ tapCenterOfPlayer() }, 2000)
                                }
                            }
                        }

                        if (activePlayingSource == "KURAMA") {
                            playerWebView.evaluateJavascript(
                                "(function(){ var v = document.querySelector('video'); if(v && v.paused){ v.play().catch(function(){}); } return v && v.videoHeight > 0 ? v.videoHeight + 'p' : ''; })();"
                            ) { realRes ->
                                val clean = realRes?.replace("\"", "") ?: ""
                                if (clean.isNotEmpty()) btnQuality.text = clean
                            }
                        }

                        if (tries < 12) handler.postDelayed(this, 1000)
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
            adWebView.loadUrl("about:blank")
            adRefreshHandler.removeCallbacks(adRefreshRunnable)
            params.height = RelativeLayout.LayoutParams.MATCH_PARENT
        } else {
            requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            topBar.visibility = View.VISIBLE
            tabBar.visibility = View.VISIBLE
            recyclerView.visibility = View.VISIBLE
            adWebView.visibility = View.VISIBLE
            params.height = (220 * resources.displayMetrics.density).toInt()
            loadAdBanner()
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
    }

    override fun onBackPressed() {
        if (isFullscreen) {
            toggleFullscreen()
        } else if (playerContainer.visibility == View.VISIBLE) {
            playerWebView.loadUrl("about:blank")
            playerContainer.visibility = View.GONE
            loadingOverlayText?.visibility = View.GONE
            tvTitle.text = currentTabTitle
        } else if (currentMode == "DETAIL") {
            loadComboGrid(currentCategory, currentSearchQuery, currentTabTitle)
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
