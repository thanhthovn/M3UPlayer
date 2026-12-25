package vn.thanhtho.tvm3u8

import android.app.AlertDialog
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.Gravity
import android.view.KeyEvent
import android.view.SoundEffectConstants
import android.view.View
import android.view.WindowManager
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.C
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.rtsp.RtspMediaSource
import androidx.media3.ui.PlayerView
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.floor
import kotlin.math.sin
import java.net.HttpURLConnection
import java.net.URL
import java.io.IOException
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager
import okhttp3.OkHttpClient

private class OutlinedNumberView(context: android.content.Context) : View(context) {
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = android.util.TypedValue.applyDimension(
            android.util.TypedValue.COMPLEX_UNIT_SP, 144f, resources.displayMetrics
        )
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
        strokeJoin = Paint.Join.ROUND
    }
    var number: String = ""
        set(value) { field = value; contentDescription = "Số kênh $value"; invalidate() }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (number.isEmpty()) return
        val x = width / 2f
        val y = 24f * resources.displayMetrics.density - textPaint.fontMetrics.top
        textPaint.style = Paint.Style.STROKE
        textPaint.strokeWidth = 4f * resources.displayMetrics.density
        textPaint.color = Color.rgb(231, 75, 42)
        canvas.drawText(number, x, y, textPaint)
        textPaint.style = Paint.Style.FILL
        textPaint.color = Color.rgb(255, 224, 112)
        canvas.drawText(number, x, y, textPaint)
    }
}
data class PlaylistSource(val name: String, val value: String)
data class Channel(val name: String, val url: String, val logo: String, val group: String = "")
data class Place(val name: String, val latitude: Double, val longitude: Double)
data class Province(val name: String, val latitude: Double, val longitude: Double, val communes: List<Place>)

private enum class AppTheme(val displayName: String) {
    LIGHT("MacOS"), MILITARY("GreenArmy")
}

private class AppPalette(theme: AppTheme) {
    private val military = theme == AppTheme.MILITARY
    private fun color(light: Int, dark: Int): Int = (if (military) dark else light) or 0xFF000000.toInt()

    val canvas = color(0xDEE4EE, 0x22291D)
    val surface = color(0xEFF2F8, 0x303B29)
    val channelSurface = if (military) Color.TRANSPARENT else Color.rgb(216, 220, 226)
    val playerChannelSurface = color(0xEFF2F8, 0x303B29)
    val focusedChannelSurface = color(0xF5C18C, 0xB8D98C)
    val focusedChannelBorder = color(0x275B30, 0xB4D284)
    val logoFrameBorder = color(0x6C7461, 0x879572)
    val panel = color(0xE9EEF6, 0x333F2B)
    val menuSurface = color(0xCCD8EC, 0x36442C)
    val groupButtonSurface = color(0xD2DEF8, 0x455638)
    val refreshButtonSurface = color(0xBDDEF0, 0x405139)
    val dateSurface = color(0xE5E9FD, 0x425333)
    val timeSurface = color(0xE2D5F4, 0x4A5C38)
    val weatherSurface = color(0xC1E2D6, 0x354931)
    val focusedWeatherSurface = color(0xAEDCCC, 0x4B633D)
    val border = color(0xB0BDD0, 0x657553)
    val ink = color(0x1E2837, 0xF5F4E7)
    val muted = color(0x526276, 0xCCD5C0)
    val accent = color(0x145BBB, 0xC4DE94)
    val selection = color(0xCADAF2, 0x4C603D)
}

class MainActivity : ComponentActivity() {
    private val prefs by lazy { getSharedPreferences("m3u_player", MODE_PRIVATE) }
    private var appTheme = AppTheme.LIGHT
    private var palette = AppPalette(appTheme)
    private val io = Executors.newSingleThreadExecutor()
    private val playlistIo = Executors.newFixedThreadPool(2)
    private val playlistRequestLock = Any()
    @Volatile private var activePlaylistConnection: HttpURLConnection? = null
    private var activePlaylistTask: Future<*>? = null
    private val logoIo = Executors.newFixedThreadPool(6)
    private val logoLock = Any()
    private val logoCache = object : LruCache<String, Bitmap>(
        (Runtime.getRuntime().maxMemory() / 1024 / 16).toInt().coerceIn(2 * 1024, 16 * 1024)
    ) {
        override fun sizeOf(key: String, value: Bitmap) = (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val pendingLogoTargets = mutableMapOf<String, MutableList<ImageView>>()
    private var channelRenderGeneration = 0
    private var sources = mutableListOf<PlaylistSource>()
    private var channels = listOf<Channel>()
    private var mainChannelsBeforeTemporary: List<Channel>? = null
    private var mainChannelIndexBeforeTemporary = -1
    private var mainChannelGroupBeforeTemporary: String? = null
    private var temporaryPlaylistActive = false
    private var temporaryPlaylistSource: PlaylistSource? = null
    private var temporaryDirectPlayback = false
    private var provinces = listOf<Province>()
    private var weatherLatitude = 21.0285
    private var weatherLongitude = 105.8542
    private var weatherPlaceName = "Hà Nội"
    private var weatherProvinceIndex = 0
    private var weatherCommuneIndex = 0
    private var player: ExoPlayer? = null
    private lateinit var root: FrameLayout
    private lateinit var video: PlayerView
    private lateinit var listPanel: LinearLayout
    private lateinit var channelRows: LinearLayout
    private lateinit var playScreen: FrameLayout
    private lateinit var numericChannelOverlay: OutlinedNumberView
    private lateinit var qualityInfo: TextView
    private lateinit var homePanel: LinearLayout
    private lateinit var homeHeader: LinearLayout
    private lateinit var channelGrid: GridLayout
    private lateinit var clockInfo: TextView
    private lateinit var timeInfo: TextView
    private lateinit var weatherInfo: TextView
    private lateinit var settingsButton: Button
    private lateinit var refreshButton: Button
    private lateinit var channelGroupButton: Button
    private lateinit var lastChannelButton: Button
    private lateinit var startupPrompt: TextView
    private var wideWeatherLayout = false
    private var compactHeader = false
    private var wideWeatherMaxWidthDp = 420
    private var currentChannel = -1
    private var selectedChannelGroup: String? = null
    private var selectedVideoResolution: Int? = null
    private var selectedVideoBitrateKbps: Int? = null
    private var estimatedBandwidthKbps: Int? = null
    private var startupModeAtLaunch = 0
    private var startupChannelAtLaunch = 1
    private var startupActionPending = false
    @Volatile private var playlistLoadId = 0
    private var listVisible = false
    private var playbackMimeAttempts = listOf<String?>(null)
    private var playbackMimeAttemptIndex = 0
    private var returnHomeOnPlaybackError = false
    private val playbackTrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
    private val playbackSslContext: SSLContext by lazy {
        SSLContext.getInstance("TLS").apply { init(null, arrayOf(playbackTrustManager), SecureRandom()) }
    }
    private val playbackHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .sslSocketFactory(playbackSslContext.socketFactory, playbackTrustManager)
            .hostnameVerifier { _, _ -> true }
            .build()
    }
    private val uiHandler = Handler(Looper.getMainLooper())
    private var heldGridDirection: Int? = null
    private var gridDirectionLongPressed = false
    private val jumpFromChannelGrid = Runnable {
        val direction = heldGridDirection
        if (direction != null && window.decorView.hasWindowFocus() && isChannelGridFocused()) {
            val target = if (direction == View.FOCUS_LEFT) settingsButton else weatherInfo
            gridDirectionLongPressed = target.requestFocus()
        }
    }
    private var refreshButtonCenterHeld = false
    private var refreshButtonLongPressTriggered = false
    private val refreshButtonLongPress = Runnable {
        if (refreshButtonCenterHeld && currentFocus === refreshButton && !refreshButtonLongPressTriggered) {
            refreshButtonLongPressTriggered = true
            showTemporaryLinkDialog()
        }
    }
    private val clockTick = object : Runnable {
        override fun run() {
            updateClock()
            val untilNextMinute = 60_000L - System.currentTimeMillis() % 60_000L
            uiHandler.postDelayed(this, untilNextMinute)
        }
    }
    private val pendingChannelNumber = StringBuilder()
    private val numericTuneTimeout = Runnable { tunePendingChannelNumber() }
    private val hidePlaybackQuality = Runnable {
        if (::qualityInfo.isInitialized) qualityInfo.visibility = View.GONE
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (prefs.getString("app_theme", null) == AppTheme.MILITARY.name) {
            appTheme = AppTheme.MILITARY
            palette = AppPalette(appTheme)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.getInsetsController(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        loadSources()
        startupModeAtLaunch = prefs.getInt("startup_action", 0).coerceIn(0, 2)
        startupChannelAtLaunch = prefs.getInt("startup_channel", 1)
        startupActionPending = sources.isNotEmpty()
        loadCachedChannels()
        loadPlaces()
        buildUi()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (player != null) returnToHome() else finish()
            }
        })
        uiHandler.post(clockTick)
        refreshWeather()
        renderChannels()
        if (sources.isEmpty()) startupPrompt.visibility = View.VISIBLE
        if (sources.isNotEmpty() && shouldRefreshPlaylist()) loadPlaylist()
        else applyStartupActionIfReady()
    }

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(palette.canvas); isFocusableInTouchMode = true }
        playScreen = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        video = PlayerView(this).apply {
            useController = true
            setShowBuffering(PlayerView.SHOW_BUFFERING_WHEN_PLAYING)
            setControllerAutoShow(false)
            setOnClickListener { toggleList() }
        }
        playScreen.addView(video, FrameLayout.LayoutParams(-1, -1))
        qualityInfo = text("", 8, true).apply {
            setTextColor(Color.WHITE)
            setPadding(dp(7), dp(4), dp(7), dp(4))
            background = GradientDrawable().apply {
                setColor(Color.rgb(37, 46, 58))
                cornerRadius = dp(5).toFloat()
                setStroke(dp(1), palette.muted)
            }
            visibility = View.GONE
            contentDescription = "Độ phân giải và bitrate video"
        }
        playScreen.addView(qualityInfo, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        numericChannelOverlay = OutlinedNumberView(this).apply {
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            contentDescription = "Số kênh đang nhập"
        }
        playScreen.addView(numericChannelOverlay, FrameLayout.LayoutParams(-1, -1, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        root.addView(playScreen)

        homePanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(16), dp(24), 0)
            setBackgroundColor(palette.canvas)
        }
        root.addView(homePanel, FrameLayout.LayoutParams(-1, -1))
        homeHeader = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        homePanel.addView(homeHeader, LinearLayout.LayoutParams(-1, -2))
        buildHomeHeader(resources.configuration)

        val gridScroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        channelGrid = GridLayout(this).apply { useDefaultMargins = false; alignmentMode = GridLayout.ALIGN_MARGINS }
        gridScroll.addView(channelGrid)
        homePanel.addView(gridScroll, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = dp(8) })

        startupPrompt = text("VUI LÒNG NHẤN OK ĐỂ NHẬP URL!", 26, false).apply {
            setTextColor(palette.ink)
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
            setPadding(dp(32), dp(12), dp(32), dp(12))
            visibility = View.GONE
            isFocusable = false
            isClickable = false
        }
        root.addView(startupPrompt, FrameLayout.LayoutParams(-1, -1, Gravity.CENTER))

        listPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(5), dp(2), dp(5))
        }
        val panelWidth = resources.displayMetrics.widthPixels
        val panelLp = FrameLayout.LayoutParams(panelWidth, -1, Gravity.END).apply { setMargins(0, dp(2), dp(12), dp(2)) }
        root.addView(listPanel, panelLp)
        listPanel.visibility = View.GONE
        val scroll = ScrollView(this).apply { isFillViewport = true }
        channelRows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(channelRows)
        listPanel.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        root.requestFocus()
        setContentView(root)
    }

    private fun buildHomeHeader(configuration: Configuration) {
        val headerWidthDp = configuration.screenWidthDp
        compactHeader = headerWidthDp < 640 || configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        val wideHeader = !compactHeader && headerWidthDp >= 900
        val sidePadding = dp(if (compactHeader) 12 else 24)
        homePanel.setPadding(sidePadding, dp(if (compactHeader) 8 else 16), sidePadding, 0)
        homeHeader.removeAllViews()
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        wideWeatherLayout = wideHeader
        val wideDateWidth = if (headerWidthDp < 1000) 200 else 260
        wideWeatherMaxWidthDp = (headerWidthDp - 48 - 288 - wideDateWidth - 152 - 24).coerceIn(180, 420)
        fun actionLayout(first: Boolean = false) = if (compactHeader) {
            LinearLayout.LayoutParams(0, dp(48), 1f).apply { marginStart = if (first) 0 else dp(4) }
        } else {
            LinearLayout.LayoutParams(dp(64), dp(62)).apply { leftMargin = if (first) 0 else dp(8) }
        }
        settingsButton = button("⚙", if (compactHeader) 24 else 30).apply {
            setOnClickListener { showSettingsDialog() }
            contentDescription = "Cài đặt"
            val settingsRed = Color.rgb(190, 57, 71)
            setTextColor(Color.WHITE)
            background = actionButtonDrawable(false, settingsRed)
            setOnFocusChangeListener { view, focused -> view.background = actionButtonDrawable(focused, settingsRed) }
        }
        val actionButtons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedSurface(palette.menuSurface, 16)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        }
        actionButtons.addView(settingsButton, actionLayout(first = true))
        channelGroupButton = button("☰", if (compactHeader) 22 else 27).apply {
            contentDescription = "Chọn nhóm kênh"
            setOnClickListener { showChannelGroupDialog() }
            background = actionButtonDrawable(false, palette.groupButtonSurface)
            setOnFocusChangeListener { view, focused -> view.background = actionButtonDrawable(focused, palette.groupButtonSurface) }
            visibility = View.GONE
        }
        actionButtons.addView(channelGroupButton, actionLayout())
        refreshButton = button("⟳", 34).apply {
            setOnClickListener {
                if (temporaryPlaylistActive || sources.isNotEmpty()) loadPlaylist(manual = true)
                else showUrlDialog()
            }
            setOnLongClickListener { showTemporaryLinkDialog(); true }
            background = actionButtonDrawable(false, palette.refreshButtonSurface)
            setOnFocusChangeListener { view, focused -> view.background = actionButtonDrawable(focused, palette.refreshButtonSurface) }
            gravity = Gravity.CENTER
            textSize = if (compactHeader) 11f else 9f
            includeFontPadding = false
            maxLines = if (compactHeader) 2 else 3
            setPadding(dp(2), 0, dp(2), 0)
        }
        actionButtons.addView(refreshButton, actionLayout())
        lastChannelButton = button("⚽", if (compactHeader) 22 else 26).apply {
            contentDescription = "Làm mới playlist và phát kênh cuối"
            val paleYellow = Color.rgb(240, 224, 163)
            setTextColor(Color.rgb(48, 42, 23))
            setOnClickListener {
                if (channels.isNotEmpty() && refreshButton.isEnabled) {
                    val temporarySource = temporaryPlaylistSource
                    loadPlaylist(
                        sourceOverride = temporarySource,
                        temporary = temporarySource != null,
                        playLastAfterRefresh = true
                    )
                }
            }
            background = actionButtonDrawable(false, paleYellow)
            setOnFocusChangeListener { view, focused -> view.background = actionButtonDrawable(focused, paleYellow) }
            visibility = View.GONE
        }
        actionButtons.addView(lastChannelButton, actionLayout())
        updatePlaylistButtons()
        if (compactHeader) {
            homeHeader.addView(actionButtons, LinearLayout.LayoutParams(-1, -2))
            addCompactHomeStatus()
            return
        }
        header.addView(actionButtons)
        val spacer = Space(this)
        if (wideHeader) header.addView(spacer, LinearLayout.LayoutParams(0, 1, 1f))
        clockInfo = text("", 17, true).apply {
            setTextColor(palette.ink); gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; textSize = if (wideHeader) 16f else 12f
            background = roundedSurface(palette.dateSurface, 14)
            setPadding(dp(6), dp(6), dp(6), dp(6))
        }
        header.addView(clockInfo, if (wideHeader) LinearLayout.LayoutParams(dp(wideDateWidth), -2) else LinearLayout.LayoutParams(0, -2, 1f))
        timeInfo = text("", 36, true).apply {
            setTextColor(palette.ink); gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
            background = roundedSurface(palette.timeSurface, 16)
            textSize = if (wideHeader) 47.5f else 38f
        }
        header.addView(timeInfo, LinearLayout.LayoutParams(if (wideHeader) dp(152) else dp(120), if (wideHeader) dp(72) else dp(61)).apply { leftMargin = if (wideHeader) dp(12) else dp(6) })
        if (wideHeader) {
            weatherInfo = weatherLabel().apply { textSize = 16f; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(16), dp(10), dp(16), dp(10)) }
            header.addView(weatherInfo, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, dp(88)).apply { leftMargin = dp(12) })
            homeHeader.addView(header)
        } else {
            homeHeader.addView(header)
            weatherInfo = weatherLabel().apply { textSize = 15f; maxLines = 4; ellipsize = android.text.TextUtils.TruncateAt.END; setPadding(dp(14), dp(10), dp(14), dp(10)) }
            homeHeader.addView(weatherInfo, LinearLayout.LayoutParams(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, dp(96)).apply { topMargin = dp(8); gravity = Gravity.END })
        }
    }

    private fun addCompactHomeStatus() {
        val status = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val dateCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = roundedSurface(palette.dateSurface, 14)
            setPadding(dp(8), dp(6), dp(8), dp(6))
            minimumHeight = dp(96)
        }
        timeInfo = text("", 28, true).apply {
            setTextColor(palette.ink)
            gravity = Gravity.CENTER
            includeFontPadding = false
        }
        clockInfo = text("", 11, true).apply {
            setTextColor(palette.ink)
            gravity = Gravity.CENTER
        }
        dateCard.addView(timeInfo, LinearLayout.LayoutParams(-1, -2))
        dateCard.addView(clockInfo, LinearLayout.LayoutParams(-1, -2))
        status.addView(dateCard, LinearLayout.LayoutParams(0, -1, 1f))
        weatherInfo = weatherLabel().apply {
            textSize = 13f
            minimumHeight = dp(96)
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        status.addView(weatherInfo, LinearLayout.LayoutParams(0, -1, 1.2f).apply { marginStart = dp(8) })
        homeHeader.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun loadSources() {
        sources.clear()
        try {
            val arr = JSONArray(prefs.getString("sources", "[]"))
            val loaded = mutableListOf<PlaylistSource>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (!o.optBoolean("local", false)) loaded.add(PlaylistSource(o.getString("name"), o.getString("value")))
            }
            val savedDefault = prefs.getInt("default", 0).coerceIn(0, (loaded.size - 1).coerceAtLeast(0))
            loaded.getOrNull(savedDefault)?.let(sources::add)
            if (loaded.size > 1 || arr.length() != sources.size) saveSources()
        } catch (_: Exception) { sources.clear() }
        if (sources.isEmpty()) {
            sources.add(PlaylistSource("Playlist mặc định", "https://raw.githubusercontent.com/thanhthovn/iOSPremium/refs/heads/main/TVThanhTho.m3u"))
        }
    }

    private fun loadPlaces() {
        try {
            val data = JSONObject(assets.open("locations.json").bufferedReader(Charsets.UTF_8).use { it.readText() })
            val provinceArray = data.getJSONArray("tinh")
            val communeArray = data.getJSONArray("xa")
            val communeLists = MutableList(provinceArray.length()) { mutableListOf<Place>() }
            for (i in 0 until communeArray.length()) {
                val item = communeArray.getJSONArray(i)
                val provinceIndex = item.getInt(1)
                if (provinceIndex in communeLists.indices) communeLists[provinceIndex].add(Place(item.getString(0), item.getDouble(2), item.getDouble(3)))
            }
            provinces = (0 until provinceArray.length()).map { i ->
                val p = provinceArray.getJSONArray(i)
                Province(p.getString(0), p.getDouble(1), p.getDouble(2), communeLists[i].sortedBy { it.name })
            }
            if (prefs.contains("weather_lat")) {
                weatherLatitude = prefs.getString("weather_lat", "21.0285")!!.toDoubleOrNull() ?: 21.0285
                weatherLongitude = prefs.getString("weather_lon", "105.8542")!!.toDoubleOrNull() ?: 105.8542
                weatherPlaceName = prefs.getString("weather_name", "Hà Nội") ?: "Hà Nội"
                val savedProvince = prefs.getInt("weather_province_index", -1)
                weatherProvinceIndex = if (savedProvince >= 0) savedProvince else provinces.indexOfFirst { weatherPlaceName.contains(shortPlace(it.name), true) }.coerceAtLeast(0)
                weatherProvinceIndex = weatherProvinceIndex.coerceIn(0, (provinces.size - 1).coerceAtLeast(0))
                weatherCommuneIndex = prefs.getInt("weather_commune_index", 0).coerceAtLeast(0)
                if (provinces.isNotEmpty()) weatherPlaceName = formatWeatherLocation(weatherProvinceIndex, weatherCommuneIndex)
            } else {
                val provinceIndex = provinces.indexOfFirst { it.name.contains("Lâm Đồng", true) }.takeIf { it >= 0 } ?: 0
                val province = provinces.getOrNull(provinceIndex)
                if (province != null) {
                    weatherProvinceIndex = provinceIndex
                    val communePosition = province.communes.indexOfFirst { it.name.contains("Phan Thiết", true) }
                    if (communePosition >= 0) {
                        val place = province.communes[communePosition]
                        weatherLatitude = place.latitude
                        weatherLongitude = place.longitude
                        weatherPlaceName = formatWeatherLocation(provinceIndex, communePosition + 1)
                        weatherCommuneIndex = communePosition + 1
                    } else {
                        weatherLatitude = province.latitude
                        weatherLongitude = province.longitude
                        weatherPlaceName = formatWeatherLocation(provinceIndex, 0)
                        weatherCommuneIndex = 0
                    }
                    prefs.edit().putString("weather_lat", weatherLatitude.toString()).putString("weather_lon", weatherLongitude.toString())
                        .putString("weather_name", weatherPlaceName).putInt("weather_province_index", weatherProvinceIndex)
                        .putInt("weather_commune_index", weatherCommuneIndex).apply()
                }
            }
        } catch (_: Exception) { provinces = emptyList() }
    }

    private fun shortPlace(name: String): String {
        val prefixes = listOf("Thành phố ", "Tỉnh ", "Xã ", "Phường ", "Đặc Khu ", "Đặc khu ")
        val prefix = prefixes.firstOrNull { name.startsWith(it, ignoreCase = true) }
        return if (prefix == null) name else name.substring(prefix.length)
    }

    private fun formatWeatherLocation(provinceIndex: Int, communeIndex: Int): String {
        val province = provinces.getOrNull(provinceIndex) ?: return weatherPlaceName
        val provinceType = if (province.name.startsWith("Thành phố ", true)) "Thành Phố" else "Tỉnh"
        val provinceLabel = "$provinceType ${shortPlace(province.name)}"
        val place = province.communes.getOrNull(communeIndex - 1)
        if (communeIndex <= 0 || place == null) return provinceLabel
        val placeType = when {
            place.name.startsWith("Xã ", true) -> "Xã"
            place.name.startsWith("Phường ", true) -> "Phường"
            place.name.startsWith("Đặc Khu ", true) -> "Đặc khu"
            else -> "Phường"
        }
        return "📍 $placeType ${shortPlace(place.name)}\n$provinceLabel"
    }

    private fun weatherLabel() = text("Đang cập nhật thời tiết…", 19, true).apply {
        setTextColor(palette.ink)
        gravity = Gravity.CENTER
        textAlignment = View.TEXT_ALIGNMENT_CENTER
        background = roundedSurface(palette.weatherSurface, 14)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
        isFocusable = true
        isClickable = true
        contentDescription = "Chọn vị trí thời tiết"
        setOnFocusChangeListener { view, focused ->
            view.background = roundedSurface(if (focused) palette.focusedWeatherSurface else palette.weatherSurface, 14, focused)
        }
        setOnClickListener { showLocationDialog() }
    }

    private fun updateClock() {
        if (!::clockInfo.isInitialized) return
        val locale = Locale("vi", "VN")
        val zone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
        val now = Date()
        val time = SimpleDateFormat("HH:mm", locale).apply { timeZone = zone }.format(now)
        val pattern = if (resources.displayMetrics.widthPixels / resources.displayMetrics.density >= 900) "EEEE, dd/MM/yyyy" else "dd/MM/yyyy"
        val solar = SimpleDateFormat(pattern, locale).apply { timeZone = zone }.format(now)
        val lunar = lunarDate(now)
        clockInfo.text = "$solar\n$lunar"
        if (::timeInfo.isInitialized) timeInfo.text = time
    }

    private fun showLocationDialog() {
        if (provinces.isEmpty()) { toast("Không đọc được danh sách vị trí."); return }
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24), dp(8), dp(24), dp(8)) }
        form.addView(text("TỈNH / THÀNH PHỐ", 16, true).apply { setTextColor(palette.ink) })
        val provinceSpinner = Spinner(this).apply {
            background = locationSpinnerBackground(); setPopupBackgroundDrawable(locationPopupBackground())
            isFocusable = true; isFocusableInTouchMode = true
        }
        val provinceNames = provinces.map { shortPlace(it.name) }
        provinceSpinner.adapter = locationSpinnerAdapter(provinceNames)
        form.addView(provinceSpinner, LinearLayout.LayoutParams(-1, dp(56)))
        form.addView(text("XÃ / PHƯỜNG", 16, true).apply { setTextColor(palette.ink); setPadding(0, dp(12), 0, 0) })
        val communeSpinner = Spinner(this).apply {
            background = locationSpinnerBackground(); setPopupBackgroundDrawable(locationPopupBackground())
            isFocusable = true; isFocusableInTouchMode = true
        }
        form.addView(communeSpinner, LinearLayout.LayoutParams(-1, dp(56)))
        var chosenProvince = weatherProvinceIndex.coerceIn(0, provinces.lastIndex)
        var chosenCommune = weatherCommuneIndex
        fun fillCommunes(index: Int) {
            val province = provinces[index]
            val choices = listOf("Trung tâm ${shortPlace(province.name)}") + province.communes.map { shortPlace(it.name) }
            communeSpinner.adapter = locationSpinnerAdapter(choices)
            communeSpinner.setSelection(chosenCommune.coerceIn(0, choices.lastIndex))
        }
        provinceSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                chosenProvince = position
                chosenCommune = if (position == weatherProvinceIndex) weatherCommuneIndex else 0
                fillCommunes(position)
            }
        }
        communeSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) = Unit
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { chosenCommune = position }
        }
        provinceSpinner.setSelection(chosenProvince)
        fillCommunes(chosenProvince)
        val dialog = AlertDialog.Builder(this).setTitle("VỊ TRÍ THỜI TIẾT").setView(form)
            .setNegativeButton("HỦY", null).setPositiveButton("OK", null).create()
        dialog.setOnShowListener {
            applyDialogTheme(dialog)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val province = provinces[chosenProvince]
                val place = if (chosenCommune == 0) Place(shortPlace(province.name), province.latitude, province.longitude) else province.communes[chosenCommune - 1]
                weatherLatitude = place.latitude
                weatherLongitude = place.longitude
                weatherPlaceName = formatWeatherLocation(chosenProvince, chosenCommune)
                weatherProvinceIndex = chosenProvince
                weatherCommuneIndex = chosenCommune
                prefs.edit().putString("weather_lat", weatherLatitude.toString()).putString("weather_lon", weatherLongitude.toString())
                    .putString("weather_name", weatherPlaceName).putInt("weather_province_index", chosenProvince).putInt("weather_commune_index", chosenCommune).apply()
                dialog.dismiss()
                refreshWeather()
            }
        }
        dialog.show()
        resizeDialog(dialog, 0.5f)
    }

    private fun locationSpinnerAdapter(items: List<String>) = object : ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, items) {
        init { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
            (super.getView(position, convertView, parent) as TextView).apply {
                setTextColor(palette.ink); textSize = 18f; setPadding(dp(12), dp(8), dp(42), dp(8)); isFocusable = false
            }
        override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
            (super.getDropDownView(position, convertView, parent) as TextView).apply {
                setTextColor(palette.ink); textSize = 18f; maxLines = 2; setSingleLine(false); ellipsize = null
                gravity = Gravity.CENTER_VERTICAL; minHeight = dp(64)
                layoutParams = android.widget.AbsListView.LayoutParams(-1, -2)
                setPadding(dp(16), dp(16), dp(16), dp(16))
                isFocusable = false; isClickable = false; background = selectionRowBackground()
            }
    }

    private fun locationPopupBackground() = GradientDrawable().apply {
        setColor(palette.panel); cornerRadius = dp(10).toFloat()
        setStroke(dp(1), palette.border)
    }

    private fun themedChoiceAdapter(
        items: Array<String>,
        singleChoice: Boolean = false,
        textColor: Int = palette.ink,
        focusColor: Int = palette.accent
    ) = object : ArrayAdapter<String>(
        this,
        if (singleChoice) android.R.layout.simple_list_item_single_choice else android.R.layout.simple_list_item_1,
        items
    ) {
        override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
            (super.getView(position, convertView, parent) as TextView).apply {
                setTextColor(textColor); textSize = 18f
                setPadding(dp(20), dp(12), dp(20), dp(12))
                background = selectionRowBackground(focusColor)
                if (this is CheckedTextView && singleChoice) {
                    checkMarkTintList = android.content.res.ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(palette.accent, palette.muted)
                    )
                }
            }
    }

    private fun selectionRowBackground(focusColor: Int = palette.accent) = object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var highlighted = false
        override fun draw(canvas: Canvas) {
            val rect = RectF(bounds).apply { inset(dp(2).toFloat(), dp(2).toFloat()) }
            paint.style = Paint.Style.FILL
            paint.color = if (highlighted) palette.selection else palette.panel
            canvas.drawRoundRect(rect, dp(8).toFloat(), dp(8).toFloat(), paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(if (highlighted) 2 else 1).toFloat()
            paint.color = if (highlighted) focusColor else palette.border
            canvas.drawRoundRect(rect, dp(8).toFloat(), dp(8).toFloat(), paint)
        }
        override fun onStateChange(state: IntArray): Boolean {
            val next = state.contains(android.R.attr.state_focused) || state.contains(android.R.attr.state_pressed) ||
                state.contains(android.R.attr.state_selected) || state.contains(android.R.attr.state_activated)
            if (next == highlighted) return false
            highlighted = next; invalidateSelf(); return true
        }
        override fun isStateful() = true
        override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
        @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private fun locationSpinnerBackground() = object : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private var focused = false
        override fun draw(canvas: Canvas) {
            val rect = RectF(bounds)
            paint.style = Paint.Style.FILL
            paint.color = if (focused) palette.selection else palette.panel
            canvas.drawRoundRect(rect, dp(8).toFloat(), dp(8).toFloat(), paint)
            if (focused) {
                paint.style = Paint.Style.STROKE; paint.strokeWidth = dp(3).toFloat(); paint.color = palette.accent
                val strokeRect = RectF(rect).apply { inset(dp(2).toFloat(), dp(2).toFloat()) }
                canvas.drawRoundRect(strokeRect, dp(7).toFloat(), dp(7).toFloat(), paint)
            }
            paint.style = Paint.Style.FILL; paint.color = palette.accent
            val cx = bounds.right - dp(18).toFloat(); val cy = bounds.centerY().toFloat()
            val arrow = Path().apply {
                moveTo(cx - dp(6).toFloat(), cy - dp(3).toFloat())
                lineTo(cx + dp(6).toFloat(), cy - dp(3).toFloat())
                lineTo(cx, cy + dp(4).toFloat())
                close()
            }
            canvas.drawPath(arrow, paint)
        }
        override fun onStateChange(state: IntArray): Boolean {
            val next = state.contains(android.R.attr.state_focused) || state.contains(android.R.attr.state_pressed)
            if (next == focused) return false
            focused = next; invalidateSelf(); return true
        }
        override fun isStateful() = true
        override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
        override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
        @Deprecated("Deprecated in Android") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    private fun refreshWeather() {
        if (!::weatherInfo.isInitialized) return
        setWeatherText("$weatherPlaceName\n⌁  Đang tải")
        val lat = weatherLatitude
        val lon = weatherLongitude
        io.execute {
            try {
                val endpoint = "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code&timezone=Asia%2FBangkok"
                val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply { connectTimeout = 10000; readTimeout = 12000 }
                val response = JSONObject(connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }).getJSONObject("current")
                connection.disconnect()
                val temperature = response.getDouble("temperature_2m").toInt()
                val code = response.getInt("weather_code")
                val condition = weatherCondition(code)
                runOnUiThread { if (lat == weatherLatitude && lon == weatherLongitude) setWeatherText("$weatherPlaceName\n$condition  $temperature°C") }
            } catch (_: Exception) {
                runOnUiThread { if (lat == weatherLatitude && lon == weatherLongitude) setWeatherText("$weatherPlaceName\n☁  Chưa có dữ liệu") }
            }
        }
        uiHandler.removeCallbacks(weatherTick)
        uiHandler.postDelayed(weatherTick, 30 * 60 * 1000L)
    }

    private val weatherTick = Runnable { refreshWeather() }

    private fun setWeatherText(value: String) {
        weatherInfo.text = value
        if (compactHeader) return
        val measured = (value.lines().maxOfOrNull { weatherInfo.paint.measureText(it) } ?: dp(160).toFloat()).toInt()
        val naturalWidth = measured + weatherInfo.paddingLeft + weatherInfo.paddingRight + dp(4)
        val screenWidth = resources.displayMetrics.widthPixels
        val maxWidth = if (wideWeatherLayout) {
            dp(wideWeatherMaxWidthDp)
        } else (screenWidth - dp(48)).coerceAtLeast(dp(180))
        weatherInfo.maxWidth = maxWidth
        val params = weatherInfo.layoutParams as LinearLayout.LayoutParams
        params.width = naturalWidth.coerceIn(dp(180), maxWidth)
        weatherInfo.layoutParams = params
    }

    private fun weatherCondition(code: Int): String = when (code) {
        0 -> "☀ Trời quang"
        1 -> "🌤 Ít mây"
        2 -> "⛅ Có mây"
        3 -> "☁ Nhiều mây"
        45, 48 -> "🌫 Sương mù"
        51, 53, 55, 56, 57 -> "🌦 Mưa phùn"
        61, 63, 65, 66, 67 -> "🌧 Có mưa"
        71, 73, 75, 77, 85, 86 -> "❄ Có tuyết"
        80, 81, 82 -> "🌧 Mưa rào"
        95, 96, 99 -> "⛈ Dông"
        else -> "🌡 Thời tiết"
    }

    private fun lunarDate(date: Date): String {
        val zone = TimeZone.getTimeZone("Asia/Ho_Chi_Minh")
        val cal = Calendar.getInstance(zone).apply { time = date }
        val solarDay = cal.get(Calendar.DAY_OF_MONTH); val solarMonth = cal.get(Calendar.MONTH) + 1; val solarYear = cal.get(Calendar.YEAR)
        val lunar = solarToLunar(solarDay, solarMonth, solarYear, 7.0)
        val can = arrayOf("Giáp", "Ất", "Bính", "Đinh", "Mậu", "Kỷ", "Canh", "Tân", "Nhâm", "Quý")[((lunar[2] + 6) % 10)]
        val chi = arrayOf("Tý", "Sửu", "Dần", "Mão", "Thìn", "Tỵ", "Ngọ", "Mùi", "Thân", "Dậu", "Tuất", "Hợi")[(lunar[2] + 8) % 12]
        val lunarMonths = arrayOf("Giêng", "Hai", "Ba", "Tư", "Năm", "Sáu", "Bảy", "Tám", "Chín", "Mười", "Mười Một", "Chạp")
        val monthName = lunarMonths[(lunar[1] - 1).coerceIn(0, 11)]
        return "Mồng ${lunar[0]} tháng $monthName${if (lunar[3] == 1) " nhuận" else ""}\nNăm $can $chi"
    }

    private fun solarToLunar(day: Int, month: Int, year: Int, timeZone: Double): IntArray {
        val dayNumber = jdFromDate(day, month, year)
        val k = floor((dayNumber - 2415021.076998695) / 29.530588853).toInt()
        var monthStart = newMoonDay(k + 1, timeZone)
        if (monthStart > dayNumber) monthStart = newMoonDay(k, timeZone)
        var a11 = lunarMonth11(year, timeZone)
        val b11: Int
        var lunarYear: Int
        if (a11 >= monthStart) { lunarYear = year; a11 = lunarMonth11(year - 1, timeZone); b11 = lunarMonth11(year, timeZone) }
        else { lunarYear = year + 1; b11 = lunarMonth11(year + 1, timeZone) }
        val lunarDay = dayNumber - monthStart + 1
        val diff = floor(((monthStart - a11) / 29.0)).toInt()
        var lunarMonth = diff + 11
        var leap = 0
        if (b11 - a11 > 365) {
            val leapOff = leapMonthOffset(a11, timeZone)
            if (diff >= leapOff) { lunarMonth = diff + 10; if (diff == leapOff) leap = 1 }
        }
        if (lunarMonth > 12) lunarMonth -= 12
        if (lunarMonth >= 11 && diff < 4) lunarYear -= 1
        return intArrayOf(lunarDay, lunarMonth, lunarYear, leap)
    }

    private fun jdFromDate(day: Int, month: Int, year: Int): Int {
        val a = floor((14 - month) / 12.0).toInt(); val y = year + 4800 - a; val m = month + 12 * a - 3
        var jd = day + floor((153 * m + 2) / 5.0).toInt() + 365 * y + floor(y / 4.0).toInt() - floor(y / 100.0).toInt() + floor(y / 400.0).toInt() - 32045
        if (jd < 2299161) jd = day + floor((153 * m + 2) / 5.0).toInt() + 365 * y + floor(y / 4.0).toInt() - 32083
        return jd
    }

    private fun newMoonDay(k: Int, timeZone: Double) = floor(newMoon(k) + 0.5 + timeZone / 24).toInt()

    private fun newMoon(k: Int): Double {
        val t = k / 1236.85; val t2 = t * t; val t3 = t2 * t
        val dr = Math.PI / 180
        var jd = 2415020.75933 + 29.53058868 * k + 0.0001178 * t2 - 0.000000155 * t3
        jd += 0.00033 * sin((166.56 + 132.87 * t - 0.009173 * t2) * dr)
        val m = 359.2242 + 29.10535608 * k - 0.0000333 * t2 - 0.00000347 * t3
        val mPrime = 306.0253 + 385.81691806 * k + 0.0107306 * t2 + 0.00001236 * t3
        val f = 21.2964 + 390.67050646 * k - 0.0016528 * t2 - 0.00000239 * t3
        var c = (0.1734 - 0.000393 * t) * sin(m * dr) + 0.0021 * sin(2 * dr * m)
        c -= 0.4068 * sin(mPrime * dr) + 0.0161 * sin(2 * dr * mPrime) + 0.0004 * sin(3 * dr * mPrime)
        c += 0.0104 * sin(2 * dr * f) - 0.0051 * sin(dr * (m + mPrime)) - 0.0074 * sin(dr * (m - mPrime))
        c += 0.0004 * sin(dr * (2 * f + m)) - 0.0004 * sin(dr * (2 * f - m)) - 0.0006 * sin(dr * (2 * f + mPrime)) + 0.0010 * sin(dr * (2 * f - mPrime)) + 0.0005 * sin(dr * (2 * mPrime + m))
        val deltaT = if (t < -11) 0.001 + 0.000839 * t + 0.0002261 * t2 - 0.00000845 * t3 - 0.000000081 * t * t3 else -0.000278 + 0.000265 * t + 0.000262 * t2
        return jd + c - deltaT
    }

    private fun sunLongitude(jdn: Double): Double {
        val t = (jdn - 2451545.0) / 36525; val t2 = t * t; val dr = Math.PI / 180
        val m = 357.52910 + 35999.05030 * t - 0.0001559 * t2 - 0.00000048 * t * t2
        val l0 = 280.46645 + 36000.76983 * t + 0.0003032 * t2
        val dl = (1.914600 - 0.004817 * t - 0.000014 * t2) * sin(dr * m) + (0.019993 - 0.000101 * t) * sin(2 * dr * m) + 0.000290 * sin(3 * dr * m)
        return ((l0 + dl) * dr) % (2 * Math.PI)
    }

    private fun sunSector(day: Int, timeZone: Double) = floor(sunLongitude(day - 0.5 - timeZone / 24) / Math.PI * 6).toInt()

    private fun lunarMonth11(year: Int, timeZone: Double): Int {
        val off = jdFromDate(31, 12, year) - 2415021
        val k = floor(off / 29.530588853).toInt()
        var nm = newMoonDay(k, timeZone)
        if (sunSector(nm, timeZone) >= 9) nm = newMoonDay(k - 1, timeZone)
        return nm
    }

    private fun leapMonthOffset(a11: Int, timeZone: Double): Int {
        val k = floor(0.5 + (a11 - 2415021.076998695) / 29.530588853).toInt()
        var last = 0; var i = 1; var arc = sunSector(newMoonDay(k + i, timeZone), timeZone)
        do { last = arc; i++; arc = sunSector(newMoonDay(k + i, timeZone), timeZone) } while (arc != last && i < 14)
        return i - 1
    }

    private fun saveSources() {
        val arr = JSONArray()
        sources.firstOrNull()?.let { arr.put(JSONObject().put("name", it.name).put("value", it.value)) }
        prefs.edit().putString("sources", arr.toString()).putInt("default", 0).apply()
    }

    private fun showSettingsDialog() {
        val items = arrayOf(
            "NHẬP URL PLAYLIST", "CÀI ĐẶT TỰ PHÁT", "TỰ ĐỘNG CẬP NHẬT PLAYLIST",
            "GIAO DIỆN APPS: ${appTheme.displayName}", "THÔNG TIN PHẦN MỀM"
        )
        AlertDialog.Builder(this).setTitle("CÀI ĐẶT").setAdapter(themedChoiceAdapter(items)) { _, which ->
            when (which) {
                0 -> showUrlDialog()
                1 -> showStartupBehaviorDialog()
                2 -> showRefreshIntervalDialog()
                3 -> toggleAppearance()
                4 -> showSoftwareLicenseDialog()
            }
        }.setNegativeButton("ĐÓNG", null).create().also { dialog ->
            dialog.show(); applyDialogTheme(dialog)
            resizeDialog(dialog, if (compactHeader) 0.94f else 0.54f)
        }
    }

    private fun toggleAppearance() {
        appTheme = if (appTheme == AppTheme.LIGHT) AppTheme.MILITARY else AppTheme.LIGHT
        palette = AppPalette(appTheme)
        prefs.edit().putString("app_theme", appTheme.name).apply()
        root.setBackgroundColor(palette.canvas)
        homePanel.setBackgroundColor(palette.canvas)
        startupPrompt.setTextColor(palette.ink)
        rebuildHomeHeader(resources.configuration)
        renderChannels()
    }

    private fun showChannelGroupDialog() {
        val groups = channels.map { it.group.trim() }.distinct().sortedWith(String.CASE_INSENSITIVE_ORDER)
        val choices = buildList {
            add("Tất cả các kênh")
            addAll(groups.filter { it.isNotEmpty() })
            if (groups.any { it.isEmpty() }) add("Chưa phân nhóm")
        }
        val selectedIndex = when {
            selectedChannelGroup == null -> 0
            selectedChannelGroup!!.isEmpty() -> choices.indexOf("Chưa phân nhóm").coerceAtLeast(0)
            else -> choices.indexOf(selectedChannelGroup).coerceAtLeast(0)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("NHÓM KÊNH")
            .setAdapter(themedChoiceAdapter(choices.toTypedArray(), singleChoice = true, textColor = palette.ink)) { dialogInterface, which ->
                selectedChannelGroup = when {
                    which == 0 -> null
                    choices[which] == "Chưa phân nhóm" -> ""
                    else -> choices[which]
                }
                dialogInterface.dismiss()
                renderChannels()
            }
            .setNegativeButton("ĐÓNG", null)
            .create()
        dialog.show()
        dialog.listView.choiceMode = ListView.CHOICE_MODE_SINGLE
        dialog.listView.setItemChecked(selectedIndex, true)
        applyDialogTheme(dialog, listTextColor = palette.ink)
        resizeDialog(dialog, if (compactHeader) 0.94f else 0.6f)
    }

    private fun showStartupBehaviorDialog() {
        val options = arrayOf("Tự phát kênh số…", "Tự focus đến kênh số…", "Trỏ đến kênh đầu (mặc định)")
        val checked = when (prefs.getInt("startup_action", 0)) { 1 -> 0; 2 -> 1; else -> 2 }
        AlertDialog.Builder(this).setTitle("CÀI ĐẶT TỰ PHÁT")
            .setSingleChoiceItems(
                themedChoiceAdapter(options, singleChoice = true, textColor = palette.ink, focusColor = palette.accent),
                checked
            ) { dialog, which ->
                when (which) {
                    0 -> { dialog.dismiss(); showStartupChannelDialog(1) }
                    1 -> { dialog.dismiss(); showStartupChannelDialog(2) }
                    else -> {
                        prefs.edit().putInt("startup_action", 0).apply()
                        dialog.dismiss()
                        toast("Đã chọn trỏ đến kênh đầu khi mở app.")
                    }
                }
            }
            .setNegativeButton("ĐÓNG", null).create().also { dialog ->
                dialog.show(); applyDialogTheme(dialog, listTextColor = palette.ink); resizeDialog(dialog, if (compactHeader) 0.94f else 0.6f)
            }
    }

    private fun showStartupChannelDialog(action: Int) {
        val input = EditText(this).apply {
            textSize = 22f
            setSingleLine(true)
            setPadding(dp(12), dp(12), dp(12), dp(12))
            gravity = Gravity.CENTER
            setTextColor(palette.ink)
            backgroundTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(prefs.getInt("startup_channel", 1).toString())
            setSelection(text.length)
        }
        val title = if (action == 1) "TỰ PHÁT KÊNH SỐ" else "TỰ FOCUS ĐẾN KÊNH SỐ"
        val inputContainer = FrameLayout(this).apply {
            addView(input, FrameLayout.LayoutParams(dp(80), -2, Gravity.CENTER))
        }
        AlertDialog.Builder(this).setTitle(title).setView(inputContainer)
            .setNegativeButton("HỦY", null).setPositiveButton("LƯU", null).create().also { dialog ->
                dialog.setOnShowListener {
                    applyDialogTheme(dialog)
                    centerStartupNumberDialog(dialog)
                    dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                        val number = input.text.toString().toIntOrNull()
                        if (number == null || number < 1) {
                            input.error = "Nhập số kênh từ 1 trở lên"
                            return@setOnClickListener
                        }
                        if (channels.isNotEmpty() && number > channels.size) {
                            input.error = "Playlist hiện có ${channels.size} kênh"
                            return@setOnClickListener
                        }
                        prefs.edit().putInt("startup_action", action).putInt("startup_channel", number).apply()
                        dialog.dismiss()
                        toast("Đã lưu cài đặt mở app.")
                    }
                }
                dialog.show()
                resizeDialog(dialog, 0.44f)
            }
    }

    private fun centerStartupNumberDialog(dialog: AlertDialog) {
        val titleId = resources.getIdentifier("alertTitle", "id", "android")
        dialog.findViewById<TextView>(titleId)?.apply {
            gravity = Gravity.CENTER
            textAlignment = View.TEXT_ALIGNMENT_CENTER
        }
        val panelId = resources.getIdentifier("buttonPanel", "id", "android")
        (dialog.findViewById<View>(panelId) as? LinearLayout)?.apply {
            gravity = Gravity.CENTER
            listOf("leftSpacer", "rightSpacer", "spacer").forEach { name ->
                val spacerId = resources.getIdentifier(name, "id", "android")
                findViewById<View>(spacerId)?.visibility = View.GONE
            }
            listOf(AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_POSITIVE).forEach { which ->
                (dialog.getButton(which).layoutParams as? LinearLayout.LayoutParams)?.let { params ->
                    params.weight = 0f
                    dialog.getButton(which).layoutParams = params
                }
            }
        }
    }

    private fun resizeDialog(dialog: AlertDialog, widthFactor: Float) {
        val window = dialog.window ?: return
        window.decorView.post {
            if (!dialog.isShowing) return@post
            val screenWidth = resources.displayMetrics.widthPixels
            val currentWidth = window.decorView.width.takeIf { it > 0 } ?: screenWidth
            val maximumWidth = (screenWidth - dp(24)).coerceAtLeast(dp(1))
            val minimumWidth = dp(if (widthFactor <= 0.4f) 120 else 180).coerceAtMost(screenWidth)
            val width = (currentWidth * widthFactor).toInt().coerceIn(minimumWidth, maximumWidth)
            window.setLayout(width, WindowManager.LayoutParams.WRAP_CONTENT)
        }
    }

    private fun applyStartupActionIfReady() {
        if (!startupActionPending || channels.isEmpty()) return
        startupActionPending = false
        val index = if (startupModeAtLaunch == 0) 0 else startupChannelAtLaunch - 1
        if (index !in channels.indices) {
            toast("Playlist hiện có ${channels.size} kênh, không có kênh số $startupChannelAtLaunch.")
            focusHomeChannel(0)
            return
        }
        when (startupModeAtLaunch) {
            1 -> playChannel(index)
            else -> focusHomeChannel(index)
        }
    }

    private fun focusHomeChannel(index: Int, attempts: Int = 0) {
        if (player != null || isFinishing) return
        val position = visiblePosition(index)
        if (position < 0 && index in channels.indices) {
            selectedChannelGroup = channels[index].group.trim().takeIf { it.isNotEmpty() }
            renderChannels()
        }
        val target = channelGrid.getChildAt(visiblePosition(index).takeIf { it >= 0 } ?: 0)
        if (target != null) {
            target.post {
                val scrollView = channelGrid.parent as? ScrollView
                scrollView?.scrollTo(0, target.top)
                target.requestFocus()
                if (!target.isFocused && attempts < 50) {
                    uiHandler.postDelayed({ focusHomeChannel(index, attempts + 1) }, 40L)
                }
            }
        }
        else if (attempts < 50) uiHandler.postDelayed({ focusHomeChannel(index, attempts + 1) }, 20L)
    }

    private fun applyDialogTheme(dialog: AlertDialog, listTextColor: Int = palette.ink) {
        dialog.window?.setBackgroundDrawable(roundedSurface(palette.panel, 18))
        dialog.window?.decorView?.let { tintDialogText(it) }
        listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE, AlertDialog.BUTTON_NEUTRAL).forEach { which ->
            dialog.getButton(which)?.apply {
                setTextColor(palette.ink)
                background = dialogButtonDrawable()
                minHeight = dp(48)
                setPadding(dp(14), 0, dp(14), 0)
                stateListAnimator = null
            }
        }
        dialog.listView?.let { list ->
            list.setBackgroundColor(palette.panel)
            for (i in 0 until list.childCount) {
                list.getChildAt(i)?.findViewById<TextView>(android.R.id.text1)?.setTextColor(listTextColor)
            }
        }
    }

    private fun tintDialogText(view: View) {
        if (view is TextView) view.setTextColor(palette.ink)
        if (view is android.view.ViewGroup) {
            for (index in 0 until view.childCount) tintDialogText(view.getChildAt(index))
        }
    }

    private fun dialogButtonDrawable() = StateListDrawable().apply {
        fun shape(focused: Boolean) = GradientDrawable().apply {
            setColor(if (focused) palette.selection else Color.TRANSPARENT)
            cornerRadius = dp(8).toFloat()
            if (focused) setStroke(dp(2), palette.accent)
        }
        addState(intArrayOf(android.R.attr.state_focused), shape(true))
        addState(intArrayOf(android.R.attr.state_pressed), shape(true))
        addState(intArrayOf(), shape(false))
    }

    private fun showSoftwareLicenseDialog() {
        val licenseText = try {
            val rawLicense = assets.open("licenses/GPL-3.0.txt").bufferedReader().use { it.readText() }
                .replace("\r\n", "\n").replace('\r', '\n').trim()
            rawLicense.split(Regex("\\n\\s*\\n"))
                .joinToString("\n\n") { paragraph ->
                    paragraph.lineSequence().joinToString(" ") { it.trim() }.replace(Regex("\\s+"), " ")
                }
        }
        catch (_: Exception) { "Không đọc được tệp GPL-3.0 đi kèm ứng dụng." }
        val version = try { packageManager.getPackageInfo(packageName, 0).versionName ?: "1.0" } catch (_: Exception) { "1.0" }
        val appInfo = "THÔNG TIN ỨNG DỤNG\n" +
            "TV m3u8 Player\n" +
            "Xem TV ở nhà bằng URL .m3u8\n" +
            "Cập nhật hàng ngày\n" +
            "Version $version\n" +
            "(c) 2026 Thánh Thơ\n" +
            "0984.394.494"
        val licenseContent = "TV m3u8 có sử dụng và chỉnh sửa phần mã phát từ M3UAndroid của oxyroid.\n" +
            "Thay đổi cho TV m3u8 ngày 31/10/2026.\n" +
            "Ứng dụng được phân phối theo GNU GPL phiên bản 3.\n" +
            "Phần mềm được cung cấp không bảo hành. Bản giấy phép đầy đủ nằm bên dưới.\n\n" + licenseText
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(16))
            addView(text(appInfo, 17, true).apply {
                setTextColor(palette.ink); gravity = Gravity.CENTER; textAlignment = View.TEXT_ALIGNMENT_CENTER
                setPadding(dp(8), dp(4), dp(8), dp(16)); setLineSpacing(dp(3).toFloat(), 1f)
            }, LinearLayout.LayoutParams(-1, -2))
            addView(View(this@MainActivity).apply { setBackgroundColor(palette.border) }, LinearLayout.LayoutParams(-1, dp(1)))
            addView(text(licenseContent, 14, false).apply {
                setTextColor(palette.ink)
                gravity = Gravity.START
                textAlignment = View.TEXT_ALIGNMENT_GRAVITY
                setPadding(dp(8), dp(14), dp(8), dp(4))
                setLineSpacing(dp(3).toFloat(), 1f)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    justificationMode = android.text.Layout.JUSTIFICATION_MODE_INTER_WORD
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            addView(content)
        }
        AlertDialog.Builder(this).setTitle("THÔNG TIN PHẦN MỀM").setView(scroll)
            .setPositiveButton("ĐÓNG", null).create().also { dialog ->
                dialog.show(); applyDialogTheme(dialog); resizeDialog(dialog, 1.3f)
            }
    }

    private val refreshIntervals = intArrayOf(1, 3, 7, 30)

    private fun showRefreshIntervalDialog() {
        val current = prefs.getInt("refresh_interval_days", 1).let { value -> refreshIntervals.indexOf(value).coerceAtLeast(0) }
        val choices = arrayOf("Mỗi 1 ngày", "Mỗi 3 ngày", "Mỗi 7 ngày", "Mỗi 30 ngày")
        val dialog = AlertDialog.Builder(this)
            .setTitle("TỰ ĐỘNG CẬP NHẬT PLAYLIST")
            .setAdapter(themedChoiceAdapter(choices, singleChoice = true)) { dialog, which ->
                prefs.edit().putInt("refresh_interval_days", refreshIntervals[which]).apply()
                dialog.dismiss()
                if (sources.isNotEmpty() && shouldRefreshPlaylist()) loadPlaylist()
            }
            .setNegativeButton("ĐÓNG", null)
            .create()
        dialog.show()
        dialog.listView.choiceMode = ListView.CHOICE_MODE_SINGLE
        dialog.listView.setItemChecked(current, true)
        applyDialogTheme(dialog)
        resizeDialog(dialog, 0.6f)
    }

    private fun shouldRefreshPlaylist(): Boolean {
        if (sources.isEmpty()) return false
        val selectedSource = sources.first().value
        if (prefs.getString("playlist_cache_source", null) != selectedSource) return true
        val intervalDays = prefs.getInt("refresh_interval_days", 1).coerceIn(1, 30)
        val lastUpdate = prefs.getLong("playlist_last_update", 0L)
        return lastUpdate == 0L || System.currentTimeMillis() - lastUpdate >= intervalDays * 24L * 60L * 60L * 1000L
    }

    private fun loadCachedChannels() {
        if (sources.isEmpty()) { channels = emptyList(); return }
        val selectedSource = sources.first().value
        if (prefs.getString("playlist_cache_source", null) != selectedSource) { channels = emptyList(); return }
        channels = try {
            val array = JSONArray(prefs.getString("playlist_cache", "[]"))
            (0 until array.length()).map { i ->
                val item = array.getJSONObject(i)
                Channel(item.getString("name"), item.getString("url"), item.optString("logo", ""), item.optString("group", ""))
            }
        } catch (_: Exception) { emptyList() }
    }

    private fun serializeChannels(parsed: List<Channel>): String {
        val array = JSONArray()
        parsed.forEach { channel ->
            array.put(JSONObject().put("name", channel.name).put("url", channel.url).put("logo", channel.logo).put("group", channel.group))
        }
        return array.toString()
    }

    private fun saveCachedChannels(json: String, sourceUrl: String) {
        prefs.edit().putString("playlist_cache", json).putString("playlist_cache_source", sourceUrl)
            .putLong("playlist_last_update", System.currentTimeMillis()).apply()
    }

    private fun showUrlDialog() {
        val savedUrl = sources.firstOrNull()?.value.orEmpty()
        val input = EditText(this).apply {
            textSize = 18f; setSingleLine(true); setPadding(dp(12), dp(12), dp(12), dp(12))
            setTextColor(palette.ink); setHintTextColor(palette.muted)
            backgroundTintList = android.content.res.ColorStateList.valueOf(palette.accent)
            setText("https://")
            setSelection(text.length)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        AlertDialog.Builder(this).setTitle(if (savedUrl.isBlank()) "NHẬP URL PLAYLIST" else "ĐỔI URL PLAYLIST").setView(input)
            .setNegativeButton("HỦY", null).setPositiveButton("LƯU & TẢI", null).create().also { d ->
                d.setOnShowListener { applyDialogTheme(d); d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                    val value = input.text.toString().trim()
                    if (value.isBlank() || value == "https://" || value == "http://") {
                        input.error = "Vui lòng nhập đầy đủ URL!"
                        return@setOnClickListener
                    }
                    if (!(value.startsWith("http://") || value.startsWith("https://"))) { input.error = "Nhập link http hoặc https"; return@setOnClickListener }
                    val name = value.substringAfterLast('/').substringBefore('?').ifBlank { "Playlist" }
                    d.dismiss()
                    loadPlaylist(sourceOverride = PlaylistSource(name, value))
                } }
                d.show()
            }
    }

    private fun showTemporaryLinkDialog() {
        fun urlInput(hint: String) = EditText(this).apply {
            textSize = 16f
            setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setTextColor(palette.ink)
            setHintTextColor(palette.muted)
            this.hint = hint
            background = GradientDrawable().apply {
                setColor(palette.surface)
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), palette.border)
            }
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_URI
        }
        val playlistInput = urlInput("https://example.com/playlist.m3u")
        val streamInput = urlInput("https://example.com/live/stream.m3u8")
        fun actionButton(label: String, onClick: () -> Unit) = button(label, 15).apply {
            setTextColor(palette.ink)
            background = actionButtonDrawable(false)
            setOnFocusChangeListener { view, focused -> view.background = actionButtonDrawable(focused) }
            setOnClickListener { onClick() }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(14))
            background = GradientDrawable().apply {
                setColor(palette.panel)
                cornerRadius = dp(14).toFloat()
                setStroke(dp(1), palette.border)
            }
        }
        container.addView(text("📺 NHẬP LINK .M3U HOẶC .M3U8", 19, true).apply {
            setTextColor(palette.ink); gravity = Gravity.CENTER; setPadding(0, 0, 0, dp(12))
        }, LinearLayout.LayoutParams(-1, -2))

        fun addEntry(label: String, input: EditText, onSubmit: (String) -> Unit) {
            container.addView(text(label, 14, true).apply {
                setTextColor(palette.ink); setPadding(dp(2), dp(7), 0, dp(5))
            }, LinearLayout.LayoutParams(-1, -2))
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
            row.addView(input, LinearLayout.LayoutParams(0, dp(48), 1f))
            row.addView(actionButton("OK") {
                val value = input.text.toString().trim()
                if (!value.startsWith("http://", true) && !value.startsWith("https://", true)) {
                    input.error = "Nhập URL đầy đủ bắt đầu bằng http:// hoặc https://"
                } else onSubmit(value)
            }, LinearLayout.LayoutParams(dp(68), dp(48)).apply { leftMargin = dp(8) })
            container.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        val dialog = AlertDialog.Builder(this).setView(container).create()
        addEntry("📋 LINK LIST .M3U", playlistInput) { value ->
            dialog.dismiss()
            val name = value.substringAfterLast('/').substringBefore('?').ifBlank { "Playlist tạm" }
            loadPlaylist(sourceOverride = PlaylistSource(name, value), temporary = true)
        }
        addEntry("▶ LINK .M3U8 STREAMING", streamInput) { value ->
            dialog.dismiss()
            playTemporaryStream(value)
        }
        container.addView(actionButton("HỦY") { dialog.dismiss() }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(14) })
        dialog.show()
        applyDialogTheme(dialog)
        resizeDialog(dialog, 0.9f)
    }

    private fun playTemporaryStream(url: String) {
        if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) {
            toast("Nhập URL đầy đủ bắt đầu bằng http:// hoặc https://")
            return
        }
        if (!temporaryPlaylistActive) {
            mainChannelsBeforeTemporary = channels
            mainChannelIndexBeforeTemporary = currentChannel
            mainChannelGroupBeforeTemporary = selectedChannelGroup
        }
        temporaryPlaylistActive = true
        temporaryDirectPlayback = true
        selectedChannelGroup = null
        channels = listOf(Channel("Phát tạm", url, ""))
        currentChannel = 0
        startupPrompt.visibility = View.GONE
        renderChannels()
        playChannel(0)
    }

    private fun restoreMainPlaylistFromTemporary() {
        if (!temporaryPlaylistActive) return
        channels = mainChannelsBeforeTemporary ?: channels
        currentChannel = mainChannelIndexBeforeTemporary
        selectedChannelGroup = mainChannelGroupBeforeTemporary
        mainChannelsBeforeTemporary = null
        mainChannelIndexBeforeTemporary = -1
        mainChannelGroupBeforeTemporary = null
        temporaryPlaylistActive = false
        temporaryPlaylistSource = null
        temporaryDirectPlayback = false
        startupPrompt.visibility = if (sources.isEmpty()) View.VISIBLE else View.GONE
        renderChannels()
    }

    private fun loadPlaylist(
        manual: Boolean = false,
        sourceOverride: PlaylistSource? = null,
        temporary: Boolean = false,
        playLastAfterRefresh: Boolean = false
    ) {
        if (playLastAfterRefresh) startupActionPending = false
        if (!temporary && temporaryPlaylistActive) restoreMainPlaylistFromTemporary()
        val loadId = ++playlistLoadId
        synchronized(playlistRequestLock) {
            activePlaylistConnection?.disconnect()
            activePlaylistConnection = null
            activePlaylistTask?.cancel(true)
            activePlaylistTask = null
        }
        if (player == null) {
            listVisible = false
            homePanel.visibility = View.VISIBLE
            listPanel.visibility = View.GONE
        } else showList(true)
        if (sources.isEmpty() && sourceOverride == null) {
            channels = emptyList()
            renderChannels()
            return
        }
        refreshButton.isEnabled = false
        refreshButton.alpha = .55f
        val source = sourceOverride ?: sources.first()
        fun handlePlaylistReady() {
            if (playLastAfterRefresh) {
                if (!isFinishing && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                    playChannel(channels.lastIndex, hideList = true, returnHomeOnError = true)
                }
            } else {
                applyStartupActionIfReady()
            }
        }
        val requestTask = playlistIo.submit {
            try {
                if (isDirectMediaUrl(source.value) && !source.value.contains(".m3u8", true)) {
                    val directName = source.name.substringBeforeLast('.', source.name).ifBlank { "Kênh trực tiếp" }
                    val directChannels = listOf(Channel(directName, source.value, ""))
                    val cachedJson = serializeChannels(directChannels)
                    runOnUiThread { if (loadId == playlistLoadId) {
                        refreshButton.isEnabled = true; refreshButton.alpha = 1f
                        if (sourceOverride != null && !temporary) { sources.clear(); sources.add(source); saveSources() }
                        startupPrompt.visibility = View.GONE
                        if (temporary) {
                            if (!temporaryPlaylistActive) {
                                mainChannelsBeforeTemporary = channels
                                mainChannelIndexBeforeTemporary = currentChannel
                                mainChannelGroupBeforeTemporary = selectedChannelGroup
                            }
                            temporaryPlaylistActive = true
                            temporaryPlaylistSource = source
                            temporaryDirectPlayback = false
                            selectedChannelGroup = null
                            channels = directChannels
                        } else channels = directChannels
                        if (!temporary) saveCachedChannels(cachedJson, source.value)
                        renderChannels()
                        handlePlaylistReady()
                        if (manual) toast("Đã cập nhật playlist.")
                    } }
                    return@submit
                }
                var resolvedPlaylistUrl = source.value
                val connection = (URL(source.value).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 25000
                    readTimeout = 30000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "TV-m3u8/1.0")
                    setRequestProperty("Accept", "application/vnd.apple.mpegurl, audio/x-mpegurl, text/plain, */*")
                    val host = url.host.orEmpty()
                    if (host.equals("freem3u.xyz", true) || host.endsWith(".freem3u.xyz", true)) {
                        setRequestProperty("Referer", "https://freem3u.xyz/")
                        setRequestProperty("Origin", "https://freem3u.xyz")
                    }
                }
                val registered = synchronized(playlistRequestLock) {
                    if (loadId != playlistLoadId) false else { activePlaylistConnection = connection; true }
                }
                if (!registered) { connection.disconnect(); return@submit }
                val raw = try {
                    val code = connection.responseCode
                    if (code !in 200..299) throw IOException("Máy chủ trả HTTP $code")
                    resolvedPlaylistUrl = connection.url.toString()
                    connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                } finally {
                    connection.disconnect()
                    synchronized(playlistRequestLock) {
                        if (activePlaylistConnection === connection) activePlaylistConnection = null
                    }
                }
                val content = raw.removePrefix("\uFEFF").trimStart()
                if (content.startsWith("<html", true) || content.startsWith("<!doctype", true)) throw IOException("URL trả về trang web, không phải playlist M3U.")
                val isSingleHlsStream = content.lineSequence().any { line ->
                    val tag = line.trim().uppercase(Locale.ROOT)
                    tag.startsWith("#EXT-X-TARGETDURATION") || tag.startsWith("#EXT-X-STREAM-INF") ||
                        tag.startsWith("#EXT-X-MEDIA-SEQUENCE") || tag.startsWith("#EXT-X-MAP:") || tag.startsWith("#EXT-X-PART:")
                } && !content.contains("tvg-logo=", true) && !content.contains("group-title=", true)
                val parsed = if (isSingleHlsStream) listOf(Channel("Kênh trực tiếp", resolvedPlaylistUrl, ""))
                    else parseM3u(raw.removePrefix("\uFEFF"), resolvedPlaylistUrl)
                if (parsed.isEmpty()) throw IOException("Không tìm thấy kênh trong URL này.")
                val cachedJson = serializeChannels(parsed)
                runOnUiThread { if (loadId == playlistLoadId) {
                    refreshButton.isEnabled = true; refreshButton.alpha = 1f
                    if (sourceOverride != null && !temporary) { sources.clear(); sources.add(source); saveSources() }
                    startupPrompt.visibility = View.GONE
                    if (temporary) {
                        if (!temporaryPlaylistActive) {
                            mainChannelsBeforeTemporary = channels
                            mainChannelIndexBeforeTemporary = currentChannel
                            mainChannelGroupBeforeTemporary = selectedChannelGroup
                        }
                        temporaryPlaylistActive = true
                        temporaryPlaylistSource = source
                        temporaryDirectPlayback = false
                        selectedChannelGroup = null
                        channels = parsed
                    } else channels = parsed
                    if (!temporary) saveCachedChannels(cachedJson, source.value)
                    renderChannels()
                    handlePlaylistReady()
                    if (manual) toast("Đã cập nhật ${parsed.size} kênh.")
                } }
            } catch (e: Exception) {
                runOnUiThread {
                    if (loadId == playlistLoadId) {
                        refreshButton.isEnabled = true; refreshButton.alpha = 1f
                        val detail = e.message?.take(100) ?: "kiểm tra kết nối và URL"
                        val message = if (sourceOverride != null) "Không tải được list <${source.name}>: $detail"
                            else if (channels.isEmpty()) "Không tải được playlist: $detail"
                            else "Cập nhật lỗi · vẫn giữ ${channels.size} kênh cũ: $detail"
                        toast(message)
                        applyStartupActionIfReady()
                    }
                }
            }
        }
        synchronized(playlistRequestLock) {
            if (loadId == playlistLoadId) activePlaylistTask = requestTask else requestTask.cancel(true)
        }
    }

    private fun parseM3u(raw: String, base: String): List<Channel> {
        val out = mutableListOf<Channel>(); var name = "Kênh"; var logo = ""; var group = ""
        raw.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
            if (line.startsWith("#EXTINF", true)) {
                name = line.substringAfterLast(',', "Kênh").trim().ifBlank { "Kênh" }
                logo = Regex("(?:tvg-logo|logo)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1).orEmpty()
                group = Regex("group-title=[\"']([^\"']*)[\"']", RegexOption.IGNORE_CASE).find(line)?.groupValues?.get(1)?.trim().orEmpty()
            } else if (!line.startsWith("#")) {
                val target = try {
                    if (listOf("http://", "https://", "content://", "file://", "rtsp://", "rtmp://", "udp://", "webrtc://").any { line.startsWith(it, true) }) line
                    else URL(URL(base), line).toString()
                } catch (_: Exception) { line }
                out.add(Channel(name, target, logo, group)); name = "Kênh"; logo = ""; group = ""
            }
        }
        return out
    }

    private fun renderChannels() {
        val generation = ++channelRenderGeneration
        if (selectedChannelGroup != null && channels.none { it.group.trim() == selectedChannelGroup }) selectedChannelGroup = null
        updatePlaylistButtons()
        channelRows.removeAllViews()
        channelGrid.removeAllViews()
        val widthDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val columns = when { widthDp >= 1500 -> 6; widthDp >= 800 -> 5; widthDp >= 500 -> 3; else -> 2 }
        channelGrid.columnCount = columns
        if (channels.isNotEmpty()) renderChannelBatch(generation, 0)
    }

    private fun updatePlaylistButtons() {
        val hasChannels = channels.isNotEmpty() && !temporaryDirectPlayback
        lastChannelButton.visibility = if (hasChannels) View.VISIBLE else View.GONE
        channelGroupButton.visibility = if (hasChannels && sources.isNotEmpty()) View.VISIBLE else View.GONE
        updateRefreshButtonCount()
    }

    private fun updateRefreshButtonCount() {
        if (!::refreshButton.isInitialized) return
        refreshButton.contentDescription = "Cập nhật playlist, ${channels.size} kênh. Nhấn giữ để nhập link tạm."
        if (compactHeader) {
            val countLine = "${channels.size} KÊNH\n"
            val label = android.text.SpannableString(countLine + "⟳")
            label.setSpan(android.text.style.AbsoluteSizeSpan(24, true), countLine.length, label.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            label.setSpan(android.text.style.StyleSpan(Typeface.BOLD), countLine.length, label.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            refreshButton.text = label
            return
        }
        val countText = "${channels.size}\nKÊNH\n"
        val label = android.text.SpannableString(countText + "⟳")
        label.setSpan(android.text.style.RelativeSizeSpan(1.5f), 0, countText.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        label.setSpan(android.text.style.ForegroundColorSpan(palette.ink), 0, countText.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val channelLabelStart = countText.indexOf("KÊNH")
        label.setSpan(object : android.text.style.LineHeightSpan {
            override fun chooseHeight(text: CharSequence, start: Int, end: Int, spanstartv: Int, v: Int, fm: Paint.FontMetricsInt) {
                val tighten = dp(5)
                fm.descent -= tighten
                fm.bottom -= tighten
            }
        }, channelLabelStart, channelLabelStart + "KÊNH".length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        label.setSpan(android.text.style.AbsoluteSizeSpan(26, true), countText.length, label.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        label.setSpan(android.text.style.StyleSpan(Typeface.BOLD), countText.length, label.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        refreshButton.text = label
    }

    private fun renderChannelBatch(generation: Int, start: Int) {
        if (generation != channelRenderGeneration || isFinishing) return
        val visibleIndices = channels.indices.filter { selectedChannelGroup == null || channels[it].group.trim() == selectedChannelGroup }
        val end = (start + 24).coerceAtMost(visibleIndices.size)
        for (position in start until end) {
            val index = visibleIndices[position]
            val channel = channels[index]
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setPadding(dp(6), dp(8), dp(6), dp(12))
                background = channelItemDrawable(false, 16)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                isFocusable = true
                isClickable = true
                contentDescription = "Phát kênh ${channel.name}"
                setOnClickListener { playChannel(index) }
                setOnFocusChangeListener { view, focused ->
                    view.background = channelItemDrawable(focused, 16)
                }
            }
            val gridLogo = object : ImageView(this) {
                override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                    val width = View.MeasureSpec.getSize(widthMeasureSpec)
                    val height = if (compactHeader) width else width.coerceAtMost(dp(132))
                    super.onMeasure(widthMeasureSpec, View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
                }
            }.apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                background = GradientDrawable().apply {
                    setColor(Color.TRANSPARENT)
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(1), palette.logoFrameBorder)
                }
                setPadding(dp(8), dp(8), dp(8), dp(8))
                contentDescription = "Logo ${channel.name}"
                setImageResource(android.R.drawable.ic_media_play)
                drawable?.mutate()?.setTint(palette.muted)
            }
            if (channel.logo.isNotBlank()) loadLogo(channel.logo, gridLogo)
            card.addView(gridLogo, LinearLayout.LayoutParams(-1, -2))
            val gridLabel = text(channel.name, if (compactHeader) 16 else 19, true).apply {
                setTextColor(palette.ink)
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                setPadding(dp(4), dp(8), dp(4), 0)
                applyMilitaryChannelTextOutline(this)
            }
            card.addView(gridLabel, LinearLayout.LayoutParams(-1, -2))
            card.setOnFocusChangeListener { view, focused ->
                view.background = channelItemDrawable(focused, 16)
                gridLabel.setTextColor(if (focused && appTheme == AppTheme.MILITARY) Color.rgb(18, 59, 93) else palette.ink)
            }
            val gridLp = GridLayout.LayoutParams(
                GridLayout.spec(GridLayout.UNDEFINED, GridLayout.FILL),
                GridLayout.spec(GridLayout.UNDEFINED, 1f)
            ).apply {
                width = 0; height = -2; setMargins(dp(7), dp(7), dp(7), dp(7))
            }
            channelGrid.addView(card, gridLp)

            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(5), dp(8), dp(5))
                minimumHeight = dp(72)
                background = playerChannelItemDrawable(false, 12)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
                isFocusable = true; isClickable = true
                setOnClickListener { playChannel(index) }
                setOnFocusChangeListener { view, focused ->
                    view.background = playerChannelItemDrawable(focused, 12)
                }
            }
            val logo = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(Color.TRANSPARENT)
                setPadding(dp(5), dp(3), dp(5), dp(3))
                contentDescription = "Logo ${channel.name}"
                setImageResource(android.R.drawable.ic_media_play)
                drawable?.mutate()?.setTint(palette.muted)
            }
            if (channel.logo.isNotBlank()) loadLogo(channel.logo, logo)
            row.addView(logo, LinearLayout.LayoutParams(dp(66), dp(54)))
            val label = text(channel.name, 20, true).apply {
                setTextColor(palette.ink)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), 0, dp(6), 0)
                applyMilitaryChannelTextOutline(this)
            }
            row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
            row.setOnFocusChangeListener { view, focused ->
                view.background = playerChannelItemDrawable(focused, 12)
                label.setTextColor(if (focused && appTheme == AppTheme.MILITARY) Color.rgb(18, 59, 93) else palette.ink)
            }
            channelRows.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
            if (listVisible && player != null && (index == currentChannel || (position == 0 && visiblePosition(currentChannel) < 0))) row.requestFocus()
        }
        if (start == 0 && player == null && currentFocus !== weatherInfo &&
            homeMenuButtons().none { it === currentFocus }
        ) {
            channelGrid.getChildAt(visiblePosition(currentChannel).takeIf { it >= 0 } ?: 0)?.requestFocus()
        }
        if (end < visibleIndices.size) uiHandler.postDelayed({ renderChannelBatch(generation, end) }, 12)
    }

    private fun visibleChannelIndices(): List<Int> = channels.indices.filter {
        selectedChannelGroup == null || channels[it].group.trim() == selectedChannelGroup
    }

    private fun visiblePosition(channelIndex: Int): Int = visibleChannelIndices().indexOf(channelIndex)

    private fun loadLogo(address: String, image: ImageView) {
        image.tag = address
        logoCache.get(address)?.let { image.setImageBitmap(it); return }
        val startFetch = synchronized(logoLock) {
            val targets = pendingLogoTargets[address]
            if (targets != null) { targets.add(image); false }
            else { pendingLogoTargets[address] = mutableListOf(image); true }
        }
        if (!startFetch) return
        logoIo.execute {
            val bitmap = try {
                val conn = URL(address).openConnection().apply { connectTimeout = 5000; readTimeout = 5000 }
                try {
                    val bytes = conn.getInputStream().use { input ->
                        val output = ByteArrayOutputStream()
                        val buffer = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            if (total > 4 * 1024 * 1024) throw IOException("Logo exceeds 4 MB")
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
                    var sampleSize = 1
                    while (bounds.outWidth / sampleSize > 512 || bounds.outHeight / sampleSize > 320) sampleSize *= 2
                    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sampleSize })
                } finally { (conn as? HttpURLConnection)?.disconnect() }
            } catch (_: Exception) { null }
            if (bitmap != null) logoCache.put(address, bitmap)
            val targets = synchronized(logoLock) { pendingLogoTargets.remove(address).orEmpty() }
            runOnUiThread {
                if (bitmap != null && !isFinishing && !isDestroyed) targets.forEach { target ->
                    if (target.tag == address) target.setImageBitmap(bitmap)
                }
            }
        }
    }

    private fun playChannel(index: Int) {
        playChannel(index, hideList = true)
    }

    private fun playChannel(index: Int, hideList: Boolean, returnHomeOnError: Boolean = false) {
        if (index !in channels.indices) return
        returnHomeOnPlaybackError = returnHomeOnError
        currentChannel = index
        if (player == null) {
            val httpFactory = OkHttpDataSource.Factory(playbackHttpClient)
                .setUserAgent("TV-m3u8/1.0 (Android)")
            val dataSourceFactory = ResolvingDataSource.Factory(DefaultDataSource.Factory(this, httpFactory)) { spec ->
                val host = spec.uri.host.orEmpty()
                if (host.equals("freem3u.xyz", true) || host.endsWith(".freem3u.xyz", true)) {
                    spec.withRequestHeaders(mapOf("Referer" to "https://freem3u.xyz/", "Origin" to "https://freem3u.xyz"))
                } else spec
            }
            val mediaSourceFactory = DefaultMediaSourceFactory(this).setDataSourceFactory(dataSourceFactory)
            player = ExoPlayer.Builder(this).setMediaSourceFactory(mediaSourceFactory).build().also { exo ->
                exo.addListener(object : Player.Listener {
                    override fun onTracksChanged(tracks: Tracks) {
                        updatePlaybackQuality(tracks)
                    }

                    override fun onVideoSizeChanged(videoSize: VideoSize) {
                        if (videoSize.width > 0 && videoSize.height > 0) {
                            selectedVideoResolution = minOf(videoSize.width, videoSize.height)
                            renderPlaybackQuality()
                        }
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (player !== exo || exo.playerError !== error) return
                        val parseError = error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED ||
                            error.errorCode == PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED ||
                            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED ||
                            error.errorCode == PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED
                        val nextAttempt = playbackMimeAttemptIndex + 1
                        val retryUrl = channels.getOrNull(currentChannel)?.url
                        if (parseError && retryUrl != null && nextAttempt < playbackMimeAttempts.size) {
                            playbackMimeAttemptIndex = nextAttempt
                            val nextMimeType = playbackMimeAttempts[nextAttempt]
                            val retryItem = MediaItem.Builder().setUri(retryUrl).apply {
                                if (nextMimeType != null) setMimeType(nextMimeType)
                            }.build()
                            exo.setMediaItem(retryItem)
                            exo.prepare()
                            exo.playWhenReady = true
                            return
                        }
                        val chain = generateSequence<Throwable>(error) { it.cause }.toList()
                        val certificateFailure = chain.any { cause ->
                            cause is javax.net.ssl.SSLHandshakeException || cause.javaClass.name.contains("CertPath", true) ||
                                cause.javaClass.name.contains("Certificate", true) ||
                                cause.message.orEmpty().contains("trust anchor", true) || cause.message.orEmpty().contains("certificate", true)
                        }
                        val host = Uri.parse(channels.getOrNull(currentChannel)?.url.orEmpty()).host.orEmpty()
                        val message = if (certificateFailure) {
                            "Chứng chỉ HTTPS của ${host.ifBlank { "máy chủ kênh" }} không được thiết bị tin cậy. Kiểm tra ngày giờ Android TV; nếu vẫn lỗi, máy chủ kênh cần sửa chứng chỉ."
                        } else {
                            val reason = chain.firstNotNullOfOrNull { it.message?.takeIf(String::isNotBlank) } ?: error.errorCodeName
                            "Không phát được kênh: $reason"
                        }
                        toast(message)
                        if (returnHomeOnPlaybackError) {
                            uiHandler.post {
                                if (player === exo && exo.playerError === error && returnHomeOnPlaybackError) {
                                    returnToHome()
                                }
                            }
                        }
                    }
                })
                exo.addAnalyticsListener(object : AnalyticsListener {
                    override fun onBandwidthEstimate(
                        eventTime: AnalyticsListener.EventTime,
                        totalLoadTimeMs: Int,
                        totalBytesLoaded: Long,
                        bitrateEstimate: Long
                    ) {
                        if (selectedVideoBitrateKbps == null && estimatedBandwidthKbps == null && bitrateEstimate > 0) {
                            estimatedBandwidthKbps = (bitrateEstimate / 1000).toInt()
                            renderPlaybackQuality()
                        }
                    }
                })
                video.player = exo
            }
        }
        val address = channels[index].url
        selectedVideoResolution = null
        selectedVideoBitrateKbps = null
        estimatedBandwidthKbps = null
        uiHandler.removeCallbacks(hidePlaybackQuality)
        qualityInfo.visibility = View.GONE
        if (address.startsWith("udp://", true) || address.startsWith("webrtc://", true)) {
            toast(if (address.startsWith("udp://", true)) "Chưa hỗ trợ UDP trực tiếp. Hãy dùng HLS, DASH hoặc RTSP." else "WebRTC cần thông tin signaling riêng, không thể phát chỉ bằng URL trong M3U.")
            if (returnHomeOnPlaybackError) returnToHome()
            return
        }
        val path = address.substringBefore('?').lowercase(Locale.ROOT)
        val preferredMime = when {
            address.startsWith("rtsp://", true) -> MimeTypes.APPLICATION_RTSP
            path.endsWith(".m3u8") -> MimeTypes.APPLICATION_M3U8
            path.endsWith(".mpd") -> MimeTypes.APPLICATION_MPD
            else -> null
        }
        playbackMimeAttempts = if (address.startsWith("rtsp://", true) || address.startsWith("rtmp://", true)) {
            listOf(preferredMime)
        } else if (preferredMime == MimeTypes.APPLICATION_M3U8) {
            listOf(preferredMime, MimeTypes.APPLICATION_MPD, null)
        } else if (preferredMime == MimeTypes.APPLICATION_MPD) {
            listOf(preferredMime, MimeTypes.APPLICATION_M3U8, null)
        } else {
            listOf(null, MimeTypes.APPLICATION_M3U8, MimeTypes.APPLICATION_MPD)
        }
        playbackMimeAttemptIndex = 0
        val mediaItem = MediaItem.Builder().setUri(address).apply {
            val initialMimeType = playbackMimeAttempts.firstOrNull()
            if (initialMimeType != null) setMimeType(initialMimeType)
        }.build()
        if (address.startsWith("rtsp://", true)) {
            val rtspSource = RtspMediaSource.Factory()
                .setForceUseRtpTcp(true)
                .setSocketFactory(playbackSslContext.socketFactory)
                .createMediaSource(mediaItem)
            player!!.setMediaSource(rtspSource)
        } else {
            player!!.setMediaItem(mediaItem)
        }
        player!!.prepare(); player!!.playWhenReady = true
        if (hideList) showList(false)
        if (!hideList && listVisible) {
            val rowPosition = visiblePosition(index)
            if (rowPosition >= 0) channelRows.getChildAt(rowPosition)?.requestFocus()
        }
        video.contentDescription = "Đang phát ${channels[index].name}. Nhấn Trở về để về màn hình chính."
    }

    private fun showList(show: Boolean) {
        if (temporaryDirectPlayback) {
            listVisible = false
            listPanel.visibility = View.GONE
            homePanel.visibility = View.GONE
            return
        }
        if (player == null) {
            listVisible = false
            homePanel.visibility = View.VISIBLE
            listPanel.visibility = View.GONE
            if (show && channels.isEmpty()) showSettingsDialog()
            return
        }
        listVisible = show
        listPanel.visibility = if (show) View.VISIBLE else View.GONE
        homePanel.visibility = View.GONE
        if (show) {
            val width = (resources.displayMetrics.widthPixels - dp(24)).coerceIn(1, dp(420)) * 4 / 5
            (listPanel.layoutParams as FrameLayout.LayoutParams).also { it.width = width; listPanel.layoutParams = it }
            val rowPosition = visiblePosition(currentChannel)
            if (rowPosition >= 0) channelRows.getChildAt(rowPosition)?.requestFocus()
        }
        if (show && channels.isEmpty()) showSettingsDialog()
    }

    private fun updatePlaybackQuality(tracks: Tracks) {
        val selectedVideoFormats = tracks.groups
            .asSequence()
            .filter { it.type == C.TRACK_TYPE_VIDEO }
            .flatMap { group ->
                (0 until group.length).asSequence()
                    .filter { group.isTrackSelected(it) }
                    .map { group.getTrackFormat(it) }
            }
            .filter { it.width > 0 && it.height > 0 }
            .toList()
        val format = selectedVideoFormats.maxByOrNull { it.width.toLong() * it.height }
        selectedVideoResolution = format?.let { minOf(it.width, it.height) }
        selectedVideoBitrateKbps = format?.bitrate?.takeIf { it > 0 }?.div(1000)
        estimatedBandwidthKbps = null
        renderPlaybackQuality()
    }

    private fun renderPlaybackQuality() {
        if (!::qualityInfo.isInitialized || player == null) return
        val resolution = selectedVideoResolution
        val bitrate = selectedVideoBitrateKbps
        val estimatedBitrate = estimatedBandwidthKbps
        if (resolution == null || (bitrate == null && estimatedBitrate == null)) {
            uiHandler.removeCallbacks(hidePlaybackQuality)
            qualityInfo.visibility = View.GONE
            return
        }
        val (qualityFill, qualityText, qualityStroke) = when {
            resolution >= 1080 -> Triple(Color.rgb(212, 167, 44), Color.rgb(183, 28, 28), Color.rgb(46, 125, 50))
            resolution >= 720 -> Triple(Color.rgb(67, 160, 71), Color.rgb(239, 108, 0), Color.rgb(106, 27, 154))
            resolution >= 480 -> Triple(Color.rgb(144, 202, 249), Color.rgb(74, 20, 140), Color.rgb(239, 108, 0))
            else -> Triple(Color.rgb(97, 97, 97), Color.rgb(255, 235, 59), Color.rgb(17, 17, 17))
        }
        (qualityInfo.background as? GradientDrawable)?.apply {
            setColor(qualityFill)
            setStroke(dp(1), qualityStroke)
        }
        qualityInfo.setTextColor(qualityText)
        qualityInfo.text = if (bitrate != null) "${resolution}p (${bitrate} kbps)" else "${resolution}p (~${estimatedBitrate} kbps)"
        qualityInfo.visibility = View.VISIBLE
        uiHandler.removeCallbacks(hidePlaybackQuality)
        uiHandler.postDelayed(hidePlaybackQuality, 10_000L)
    }

    private fun toggleList() = showList(!listVisible)

    private fun changeChannel(delta: Int) {
        val visible = visibleChannelIndices()
        if (visible.isEmpty()) return
        val currentPosition = visible.indexOf(currentChannel)
        val nextPosition = if (currentPosition < 0) 0 else (currentPosition + delta + visible.size) % visible.size
        val next = visible[nextPosition]
        playChannel(next, hideList = !listVisible)
    }

    private fun queueNumericChannelDigit(digit: Int) {
        if (channels.isEmpty()) return
        val maxDigits = channels.size.toString().length.coerceAtLeast(1)
        if (pendingChannelNumber.length >= maxDigits) pendingChannelNumber.clear()
        pendingChannelNumber.append(digit)
        numericChannelOverlay.number = pendingChannelNumber.toString()
        numericChannelOverlay.visibility = View.VISIBLE
        uiHandler.removeCallbacks(numericTuneTimeout)
        when (pendingChannelNumber.length) {
            1 -> uiHandler.postDelayed(numericTuneTimeout, 3000L)
            2 -> uiHandler.postDelayed(numericTuneTimeout, 2000L)
            else -> tunePendingChannelNumber()
        }
    }

    private fun tunePendingChannelNumber() {
        val requestedChannel = pendingChannelNumber.toString().toIntOrNull()
        pendingChannelNumber.clear()
        numericChannelOverlay.visibility = View.GONE
        if (requestedChannel == null || requestedChannel == 0) return
        if (requestedChannel !in 1..channels.size) {
            toast("Playlist hiện có ${channels.size} kênh.")
            return
        }
        playChannel(requestedChannel - 1, hideList = true)
    }

    private fun numericDigitForKey(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_0, KeyEvent.KEYCODE_NUMPAD_0 -> 0
        KeyEvent.KEYCODE_1, KeyEvent.KEYCODE_NUMPAD_1 -> 1
        KeyEvent.KEYCODE_2, KeyEvent.KEYCODE_NUMPAD_2 -> 2
        KeyEvent.KEYCODE_3, KeyEvent.KEYCODE_NUMPAD_3 -> 3
        KeyEvent.KEYCODE_4, KeyEvent.KEYCODE_NUMPAD_4 -> 4
        KeyEvent.KEYCODE_5, KeyEvent.KEYCODE_NUMPAD_5 -> 5
        KeyEvent.KEYCODE_6, KeyEvent.KEYCODE_NUMPAD_6 -> 6
        KeyEvent.KEYCODE_7, KeyEvent.KEYCODE_NUMPAD_7 -> 7
        KeyEvent.KEYCODE_8, KeyEvent.KEYCODE_NUMPAD_8 -> 8
        KeyEvent.KEYCODE_9, KeyEvent.KEYCODE_NUMPAD_9 -> 9
        else -> -1
    }

    private fun returnToHome() {
        returnHomeOnPlaybackError = false
        uiHandler.removeCallbacks(hidePlaybackQuality)
        if (::qualityInfo.isInitialized) qualityInfo.visibility = View.GONE
        video.player = null
        player?.apply { playWhenReady = false; stop(); clearMediaItems(); release() }
        player = null
        if (temporaryDirectPlayback) restoreMainPlaylistFromTemporary()
        listVisible = false
        listPanel.visibility = View.GONE
        homePanel.visibility = View.VISIBLE
        val gridPosition = visiblePosition(currentChannel)
        if (gridPosition >= 0) channelGrid.getChildAt(gridPosition)?.requestFocus()
        else settingsButton.requestFocus()
    }

    private fun isChannelGridFocused(): Boolean =
        player == null && homePanel.isShown && currentFocus?.parent === channelGrid

    private fun homeMenuButtons() = listOf(settingsButton, channelGroupButton, refreshButton, lastChannelButton)

    private fun moveHomeMenuFocus(direction: Int, event: KeyEvent): Boolean {
        if (player != null || !homePanel.isShown) return false
        if (currentFocus === weatherInfo && direction == View.FOCUS_RIGHT) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0 && settingsButton.requestFocus()) {
                settingsButton.playSoundEffect(SoundEffectConstants.NAVIGATION_RIGHT)
            }
            return true
        }
        val buttons = homeMenuButtons()
        val focusedIndex = buttons.indexOfFirst { it === currentFocus }
        if (focusedIndex < 0) return false
        if (event.action == KeyEvent.ACTION_DOWN) {
            val forwardDirection = if (homeHeader.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                View.FOCUS_LEFT
            } else {
                View.FOCUS_RIGHT
            }
            val step = if (direction == forwardDirection) 1 else -1
            var index = focusedIndex + step
            while (index in buttons.indices) {
                val next = buttons[index]
                if (next.isShown && next.isEnabled && next.requestFocus(direction)) {
                    next.playSoundEffect(SoundEffectConstants.getContantForFocusDirection(direction))
                    break
                }
                index += step
            }
        }
        return true
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val direction = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
            KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
            else -> null
        }
        val heldDirection = heldGridDirection
        if (heldDirection != null && heldDirection == direction && event.action == KeyEvent.ACTION_UP) {
            uiHandler.removeCallbacks(jumpFromChannelGrid)
            heldGridDirection = null
            val moveOneChannel = !gridDirectionLongPressed && !event.isCanceled && isChannelGridFocused()
            gridDirectionLongPressed = false
            if (moveOneChannel) {
                val position = channelGrid.indexOfChild(currentFocus)
                val forwardDirection = if (channelGrid.layoutDirection == View.LAYOUT_DIRECTION_RTL) {
                    View.FOCUS_LEFT
                } else {
                    View.FOCUS_RIGHT
                }
                val step = if (heldDirection == forwardDirection) 1 else -1
                val next = channelGrid.getChildAt(position + step)
                if (next?.requestFocus(heldDirection) == true) {
                    val sound = if (heldDirection == View.FOCUS_LEFT) {
                        SoundEffectConstants.NAVIGATION_LEFT
                    } else {
                        SoundEffectConstants.NAVIGATION_RIGHT
                    }
                    next.playSoundEffect(sound)
                }
            }
            return true
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (heldDirection != null && heldDirection == direction && event.repeatCount > 0) return true
            if (heldDirection != null) {
                uiHandler.removeCallbacks(jumpFromChannelGrid)
                heldGridDirection = null
                gridDirectionLongPressed = false
            }
            if (direction != null && event.repeatCount == 0 && isChannelGridFocused()) {
                heldGridDirection = direction
                uiHandler.postDelayed(jumpFromChannelGrid, 600L)
                return true
            }
        }
        if (direction != null && moveHomeMenuFocus(direction, event)) return true

        val digit = numericDigitForKey(event.keyCode)
        if (digit >= 0 && window.decorView.hasWindowFocus()) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) queueNumericChannelDigit(digit)
            return true
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_CHANNEL_UP -> {
                if (event.action == KeyEvent.ACTION_DOWN) changeChannel(1)
                return true
            }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                if (event.action == KeyEvent.ACTION_DOWN) changeChannel(-1)
                return true
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                val focused = currentFocus
                if (event.action == KeyEvent.ACTION_DOWN && focused === refreshButton) {
                    if (event.repeatCount == 0) {
                        refreshButtonCenterHeld = true
                        refreshButtonLongPressTriggered = false
                        uiHandler.removeCallbacks(refreshButtonLongPress)
                        uiHandler.postDelayed(refreshButtonLongPress, 600L)
                    }
                    return true
                }
                if (event.action == KeyEvent.ACTION_UP) {
                    if (refreshButtonCenterHeld || refreshButtonLongPressTriggered) {
                        refreshButtonCenterHeld = false
                        uiHandler.removeCallbacks(refreshButtonLongPress)
                        val longPressed = refreshButtonLongPressTriggered
                        refreshButtonLongPressTriggered = false
                        if (longPressed) return true
                    }
                    if (player == null) {
                        if (focused == null || focused === root || !focused.performClick()) if (channels.isEmpty()) showSettingsDialog()
                    } else if (!listVisible) showList(true)
                    else if (focused == null || focused === root || !focused.performClick()) showList(false)
                }
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onDestroy() {
        uiHandler.removeCallbacks(clockTick)
        uiHandler.removeCallbacks(weatherTick)
        uiHandler.removeCallbacks(numericTuneTimeout)
        uiHandler.removeCallbacks(hidePlaybackQuality)
        uiHandler.removeCallbacks(refreshButtonLongPress)
        synchronized(playlistRequestLock) {
            activePlaylistConnection?.disconnect()
            activePlaylistConnection = null
            activePlaylistTask?.cancel(true)
            activePlaylistTask = null
        }
        video.player = null
        player?.release()
        player = null
        io.shutdownNow()
        playlistIo.shutdownNow()
        logoIo.shutdownNow()
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (::homeHeader.isInitialized) rebuildHomeHeader(newConfig)
    }

    private fun rebuildHomeHeader(configuration: Configuration) {
        val headerControls = homeMenuButtons() + weatherInfo
        val focusedControl = headerControls.indexOfFirst { it === currentFocus }
        val previousWeather = weatherInfo.text.toString()
        val refreshEnabled = refreshButton.isEnabled
        val refreshAlpha = refreshButton.alpha
        buildHomeHeader(configuration)
        refreshButton.isEnabled = refreshEnabled
        refreshButton.alpha = refreshAlpha
        updateClock()
        setWeatherText(previousWeather)
        if (focusedControl >= 0) {
            (homeMenuButtons() + weatherInfo)[focusedControl].requestFocus()
        }
    }

    override fun onStop() {
        uiHandler.removeCallbacks(jumpFromChannelGrid)
        heldGridDirection = null
        gridDirectionLongPressed = false
        if (player != null) returnToHome()
        super.onStop()
    }

    private fun text(value: String, size: Int, bold: Boolean) = TextView(this).apply { text = value; textSize = size.toFloat(); if (bold) typeface = Typeface.DEFAULT_BOLD }
    private fun button(value: String, size: Int) = Button(this).apply {
        text = value
        textSize = size.toFloat()
        isAllCaps = false
        minHeight = dp(48)
        setTextColor(palette.ink)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) defaultFocusHighlightEnabled = false
        stateListAnimator = null
    }
    private fun roundedSurface(fillColor: Int, radiusDp: Int, focused: Boolean = false) = GradientDrawable().apply {
        setColor(fillColor)
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(if (focused) 3 else 1), if (focused) palette.accent else palette.border)
    }
    private fun actionButtonDrawable(focused: Boolean, fillColor: Int = palette.surface) =
        roundedSurface(fillColor, 12, focused)

    private fun channelItemDrawable(focused: Boolean, radiusDp: Int) = GradientDrawable().apply {
        setColor(if (focused) palette.focusedChannelSurface else palette.channelSurface)
        cornerRadius = dp(radiusDp).toFloat()
        if (focused) setStroke(dp(3), palette.focusedChannelBorder)
    }

    private fun playerChannelItemDrawable(focused: Boolean, radiusDp: Int) = GradientDrawable().apply {
        setColor(if (focused) palette.focusedChannelSurface else palette.playerChannelSurface)
        cornerRadius = dp(radiusDp).toFloat()
        if (focused) setStroke(dp(3), palette.focusedChannelBorder)
    }

    private fun applyMilitaryChannelTextOutline(label: TextView) {
        if (appTheme != AppTheme.MILITARY) return
        label.setShadowLayer(dp(2).toFloat(), 0f, 0f, Color.rgb(39, 82, 31))
    }

    private fun isDirectMediaUrl(value: String): Boolean {
        val lower = value.lowercase(Locale.ROOT)
        val path = lower.substringBefore('?')
        return lower.startsWith("rtsp://") || lower.startsWith("rtmp://") || lower.startsWith("udp://") || lower.startsWith("webrtc://") ||
            listOf(".mpd", ".mp4", ".m4v", ".ts", ".mkv", ".mp3", ".aac", ".flv", ".webm").any { path.endsWith(it) }
    }
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
    private fun toast(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()
}
