package com.inweb.editor.pro

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONArray
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity() {
    companion object {
        private const val REQUEST_OPEN = 4101
        private const val REQUEST_CREATE = 4102
        private const val MAX_FILE_BYTES = 2 * 1024 * 1024
    }

    private data class Palette(
        val background: Int,
        val surface: Int,
        val card: Int,
        val text: Int,
        val muted: Int,
        val accent: Int,
        val accentText: Int,
        val border: Int,
        val editorBackground: Int,
        val editorText: Int
    )

    private data class ParsedVersion(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val stageRank: Int,
        val revision: Int
    )

    private data class ReleaseInfo(
        val tag: String,
        val name: String,
        val url: String,
        val version: ParsedVersion
    )

    private lateinit var preferences: SharedPreferences
    private lateinit var rootLayout: LinearLayout
    private var currentLanguage = "en"
    private var isEditorOpen = false
    private var currentFileName = ""
    private var currentUri: Uri? = null
    private var currentLocalFile: File? = null
    private var documentText = ""
    private var isDirty = false
    private var isMarkdownDocument = false
    private var pendingCreateName = ""
    private var pendingCreateContent = ""
    private var pendingCreateIsSaveAs = false
    private var afterPendingSave: (() -> Unit)? = null
    private var editorView: EditText? = null
    private var previewView: WebView? = null
    private var editorTitleView: TextView? = null
    private var editorSubtitleView: TextView? = null
    private var previewRunnable: Runnable? = null
    private val uiHandler = Handler(Looper.getMainLooper())

    private val isDark: Boolean
        get() = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES

    private val palette: Palette
        get() = if (isDark) {
            Palette(
                background = Color.rgb(11, 18, 32),
                surface = Color.rgb(17, 27, 43),
                card = Color.rgb(24, 38, 58),
                text = Color.rgb(235, 242, 251),
                muted = Color.rgb(151, 170, 194),
                accent = Color.rgb(82, 217, 184),
                accentText = Color.rgb(8, 25, 29),
                border = Color.rgb(46, 64, 87),
                editorBackground = Color.rgb(8, 14, 25),
                editorText = Color.rgb(222, 232, 245)
            )
        } else {
            Palette(
                background = Color.rgb(243, 247, 251),
                surface = Color.WHITE,
                card = Color.rgb(232, 239, 247),
                text = Color.rgb(20, 34, 54),
                muted = Color.rgb(91, 108, 129),
                accent = Color.rgb(8, 126, 108),
                accentText = Color.WHITE,
                border = Color.rgb(212, 223, 235),
                editorBackground = Color.rgb(15, 25, 41),
                editorText = Color.rgb(225, 235, 247)
            )
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        preferences = getSharedPreferences("inweb_editor_settings", Context.MODE_PRIVATE)
        loadLanguage()
        applyWindowChrome()
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)

        if (savedInstanceState?.getBoolean("editor_open") == true) {
            isEditorOpen = true
            currentFileName = savedInstanceState.getString("file_name", "Untitled.txt") ?: "Untitled.txt"
            currentUri = savedInstanceState.getString("file_uri")?.let(Uri::parse)
            currentLocalFile = savedInstanceState.getString("local_path")?.let(::File)
            documentText = savedInstanceState.getString("document_text", "") ?: ""
            isDirty = savedInstanceState.getBoolean("dirty", false)
            isMarkdownDocument = savedInstanceState.getBoolean("markdown", false)
        }

        if (isEditorOpen) buildEditorScreen() else buildHomeScreen()

        if (preferences.getBoolean("auto_update_check", true)) {
            uiHandler.postDelayed({
                if (!isFinishing && !isDestroyed) checkForUpdates(silent = true)
            }, 1800)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("editor_open", isEditorOpen)
        outState.putString("file_name", currentFileName)
        outState.putString("file_uri", currentUri?.toString())
        outState.putString("local_path", currentLocalFile?.absolutePath)
        outState.putString("document_text", editorView?.text?.toString() ?: documentText)
        outState.putBoolean("dirty", isDirty)
        outState.putBoolean("markdown", isMarkdownDocument)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        loadLanguage()
        applyWindowChrome()
        if (isEditorOpen) buildEditorScreen() else buildHomeScreen()
    }

    override fun onDestroy() {
        previewRunnable?.let(uiHandler::removeCallbacks)
        previewView?.let {
            it.stopLoading()
            it.destroy()
        }
        previewView = null
        super.onDestroy()
    }

    @Deprecated("Deprecated in Android, kept for API 26 compatibility")
    override fun onBackPressed() {
        if (isEditorOpen) {
            requestLeaveEditor { showHomeScreen() }
        } else {
            super.onBackPressed()
        }
    }

    private fun loadLanguage() {
        val saved = preferences.getString("language", "system") ?: "system"
        currentLanguage = when (saved) {
            "bn" -> "bn"
            "en" -> "en"
            else -> if (Locale.getDefault().language.equals("bn", ignoreCase = true)) "bn" else "en"
        }
    }

    private fun applyWindowChrome() {
        val p = palette
        window.statusBarColor = p.background
        window.navigationBarColor = p.background
        val lightBars = !isDark
        window.decorView.systemUiVisibility = if (lightBars) {
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        } else {
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        }
    }

    private fun createRoot(): LinearLayout {
        rootLayout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.background)
            setOnApplyWindowInsetsListener { view, insets ->
                val top: Int
                val bottom: Int
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars())
                    top = bars.top
                    bottom = bars.bottom
                } else {
                    @Suppress("DEPRECATION")
                    run {
                        top = insets.systemWindowInsetTop
                        bottom = insets.systemWindowInsetBottom
                    }
                }
                view.setPadding(0, top, 0, bottom)
                insets
            }
        }
        setContentView(rootLayout)
        return rootLayout
    }

    private fun buildHomeScreen() {
        isEditorOpen = false
        editorView = null
        editorTitleView = null
        editorSubtitleView = null
        val root = createRoot()

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(16), dp(16), dp(10))
        }
        val logo = TextView(this).apply {
            text = getString(R.string.logo_mark)
            textSize = 17f
            setTextColor(palette.accentText)
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            gravity = Gravity.CENTER
            background = rounded(palette.accent, dp(16))
        }
        header.addView(logo, LinearLayout.LayoutParams(dp(48), dp(48)))

        val brandColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
        }
        brandColumn.addView(makeText("iNWEB Editorᴾᴿᴼ", 18f, palette.text, true))
        brandColumn.addView(makeText("SamVer ${BuildConfig.VERSION_NAME}", 12f, palette.muted, false))
        header.addView(brandColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val menu = textButton("⋮") { showMoreMenu(it) }
        menu.contentDescription = tr("more")
        header.addView(menu, LinearLayout.LayoutParams(dp(46), dp(46)))
        root.addView(header)

        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipToPadding = false
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), dp(26))
        }

        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedWithStroke(palette.surface, palette.border, dp(24))
            setPadding(dp(20), dp(22), dp(20), dp(20))
        }
        hero.addView(makeText(tr("workspace_label"), 12f, palette.accent, true))
        val heroTitle = makeText(tr("home_title"), 27f, palette.text, true)
        heroTitle.setPadding(0, dp(10), 0, dp(8))
        hero.addView(heroTitle)
        hero.addView(makeText(tr("home_description"), 15f, palette.muted, false))

        val chips = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(16), 0, 0)
        }
        chips.addView(chip(".TXT"), LinearLayout.LayoutParams(dp(68), dp(34)).apply { marginEnd = dp(8) })
        chips.addView(chip(".MD"), LinearLayout.LayoutParams(dp(68), dp(34)))
        hero.addView(chips)
        content.addView(hero, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val newButton = primaryButton("＋  ${tr("new_file")}") { showNewFileTypeDialog() }
        content.addView(newButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(54)).apply {
            topMargin = dp(18)
        })
        val openButton = secondaryButton("▣  ${tr("open_device")}") { openFromDevice() }
        content.addView(openButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(50)).apply {
            topMargin = dp(10)
        })

        val sectionHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(26), 0, dp(10))
        }
        sectionHeader.addView(makeText(tr("private_files"), 17f, palette.text, true), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        sectionHeader.addView(makeText(tr("only_this_app"), 11f, palette.muted, false))
        content.addView(sectionHeader)
        addPrivateFiles(content)

        val footer = makeText("${tr("developer")}: ᥫᩣ🆈🅾🆄🆁◇🆂🅰🅼🅸◇🅱🅳ᴾᴿᴼシ", 11f, palette.muted, false)
        footer.setPadding(0, dp(24), 0, dp(8))
        content.addView(footer)
        content.addView(makeText("${tr("package_label")}: com.inweb.editor.pro", 11f, palette.muted, false))
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    private fun addPrivateFiles(parent: LinearLayout) {
        val files = privateDocsDirectory().listFiles()
            ?.filter { it.isFile && isSupportedFileName(it.name) }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()

        if (files.isEmpty()) {
            val empty = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                background = roundedWithStroke(palette.surface, palette.border, dp(18))
                setPadding(dp(18), dp(20), dp(18), dp(20))
            }
            empty.addView(makeText(tr("empty_title"), 15f, palette.text, true))
            val hint = makeText(tr("empty_hint"), 13f, palette.muted, false)
            hint.setPadding(0, dp(6), 0, 0)
            empty.addView(hint)
            parent.addView(empty, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            return
        }

        files.forEach { file ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedWithStroke(palette.surface, palette.border, dp(16))
                setPadding(dp(14), dp(11), dp(12), dp(11))
                setOnClickListener { openLocalFile(file) }
                setOnLongClickListener {
                    confirmDelete(file)
                    true
                }
            }
            val badge = TextView(this).apply {
                text = if (file.extension.equals("md", true)) "MD" else "TXT"
                textSize = 10f
                typeface = Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER
                setTextColor(palette.accent)
                background = rounded(palette.card, dp(10))
            }
            row.addView(badge, LinearLayout.LayoutParams(dp(43), dp(34)))
            val nameColumn = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(11), 0, 0, 0)
            }
            val name = makeText(file.name, 14f, palette.text, true)
            name.maxLines = 1
            name.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
            nameColumn.addView(name)
            nameColumn.addView(makeText(formatModified(file.lastModified()), 11f, palette.muted, false))
            row.addView(nameColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(makeText("›", 24f, palette.muted, false))
            val lp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            lp.bottomMargin = dp(8)
            parent.addView(row, lp)
        }
    }

    private fun buildEditorScreen() {
        previewRunnable?.let(uiHandler::removeCallbacks)
        previewView?.let {
            it.stopLoading()
            it.destroy()
        }
        previewView = null
        isEditorOpen = true
        val root = createRoot()
        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(8))
        }
        val back = textButton("‹") { requestLeaveEditor { showHomeScreen() } }
        back.textSize = 30f
        back.contentDescription = tr("back")
        topBar.addView(back, LinearLayout.LayoutParams(dp(46), dp(46)))

        val titleColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(4), 0)
        }
        editorTitleView = makeText(editorTitle(), 16f, palette.text, true)
        editorTitleView?.maxLines = 1
        editorTitleView?.ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
        titleColumn.addView(editorTitleView)
        editorSubtitleView = makeText(locationLabel(), 11f, palette.muted, false)
        titleColumn.addView(editorSubtitleView)
        topBar.addView(titleColumn, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        topBar.addView(primaryButton(tr("save")) { saveCurrent() }, LinearLayout.LayoutParams(dp(80), dp(42)))
        val menu = textButton("⋮") { showMoreMenu(it) }
        menu.contentDescription = tr("more")
        topBar.addView(menu, LinearLayout.LayoutParams(dp(42), dp(44)))
        root.addView(topBar)

        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(2), dp(14), dp(8))
        }
        actions.addView(secondaryButton(tr("new_short")) {
            requestLeaveEditor { showNewFileTypeDialog() }
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        actions.addView(secondaryButton(tr("open_short")) {
            requestLeaveEditor { openFromDevice() }
        }, LinearLayout.LayoutParams(0, dp(40), 1f).apply { marginEnd = dp(6) })
        actions.addView(secondaryButton(tr("save_as")) { showSaveAsDialog() }, LinearLayout.LayoutParams(0, dp(40), 1f))
        root.addView(actions)

        val editor = EditText(this).apply {
            setText(documentText)
            setTextColor(palette.editorText)
            setHintTextColor(Color.rgb(132, 151, 175))
            textSize = 15f
            typeface = Typeface.MONOSPACE
            hint = tr("editor_hint")
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_NONE
            gravity = Gravity.TOP or Gravity.START
            setPadding(dp(14), dp(14), dp(14), dp(14))
            setHorizontallyScrolling(false)
            background = rounded(palette.editorBackground, dp(14))
            isVerticalScrollBarEnabled = true
        }
        editorView = editor

        val web = WebView(this).apply {
            setBackgroundColor(if (isDark) Color.rgb(17, 26, 40) else Color.WHITE)
            settings.javaScriptEnabled = false
            settings.domStorageEnabled = false
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.blockNetworkLoads = true
            settings.setSupportZoom(false)
            webViewClient = WebViewClient()
            webChromeClient = WebChromeClient()
        }
        previewView = web

        val editorPane = makePane(tr("editor_panel"), editor)
        val previewPane = makePane(tr("preview_panel"), web)
        val panes = LinearLayout(this).apply {
            orientation = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE || resources.configuration.smallestScreenWidthDp >= 600) {
                LinearLayout.HORIZONTAL
            } else {
                LinearLayout.VERTICAL
            }
            setPadding(dp(12), dp(2), dp(12), dp(12))
        }
        if (panes.orientation == LinearLayout.HORIZONTAL) {
            panes.addView(editorPane, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginEnd = dp(6) })
            panes.addView(previewPane, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(6) })
        } else {
            panes.addView(editorPane, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { bottomMargin = dp(8) })
            panes.addView(previewPane, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        root.addView(panes, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                documentText = s?.toString().orEmpty()
                if (!isDirty) isDirty = true
                updateEditorHeader()
                schedulePreviewUpdate()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        renderPreviewNow()
    }

    private fun makePane(title: String, content: View): LinearLayout {
        val pane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedWithStroke(palette.surface, palette.border, dp(18))
            setPadding(dp(9), dp(9), dp(9), dp(9))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(1), dp(5), dp(8))
        }
        val marker = View(this).apply {
            background = rounded(palette.accent, dp(8))
        }
        header.addView(marker, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(8) })
        header.addView(makeText(title, 11f, palette.muted, true))
        pane.addView(header)
        pane.addView(content, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        return pane
    }

    private fun renderPreviewNow() {
        val web = previewView ?: return
        web.loadDataWithBaseURL(
            "https://inweb-preview.invalid/",
            MarkdownRenderer.document(documentText, isMarkdownDocument, isDark),
            "text/html",
            "UTF-8",
            null
        )
    }

    private fun schedulePreviewUpdate() {
        previewRunnable?.let(uiHandler::removeCallbacks)
        val runnable = Runnable { renderPreviewNow() }
        previewRunnable = runnable
        uiHandler.postDelayed(runnable, 180)
    }

    private fun editorTitle(): String = currentFileName + if (isDirty) " •" else ""

    private fun locationLabel(): String = when {
        currentLocalFile != null -> tr("app_storage_location")
        currentUri != null -> tr("device_storage_location")
        else -> tr("unsaved_location")
    }

    private fun updateEditorHeader() {
        editorTitleView?.text = editorTitle()
        editorSubtitleView?.text = locationLabel()
    }

    private fun makeText(text: String, size: Float, color: Int, bold: Boolean): TextView = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif", Typeface.BOLD)
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun primaryButton(text: String, onClick: () -> Unit): Button = makeButton(text, true, onClick)

    private fun secondaryButton(text: String, onClick: () -> Unit): Button = makeButton(text, false, onClick)

    private fun makeButton(text: String, primary: Boolean, onClick: () -> Unit): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 14f
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setTextColor(if (primary) palette.accentText else palette.text)
        setPadding(dp(12), dp(5), dp(12), dp(5))
        minHeight = dp(40)
        minimumHeight = dp(40)
        background = if (primary) rounded(palette.accent, dp(14)) else roundedWithStroke(palette.surface, palette.border, dp(14))
        stateListAnimator = null
        setOnClickListener { onClick() }
    }

    private fun textButton(text: String, onClick: (View) -> Unit): Button = Button(this).apply {
        this.text = text
        isAllCaps = false
        textSize = 16f
        setTextColor(palette.text)
        background = roundedWithStroke(palette.surface, palette.border, dp(14))
        setPadding(dp(6), 0, dp(6), 0)
        minHeight = dp(40)
        minimumHeight = dp(40)
        stateListAnimator = null
        setOnClickListener { onClick(this) }
    }

    private fun chip(text: String): TextView = TextView(this).apply {
        this.text = text
        textSize = 11f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(palette.accent)
        background = rounded(palette.card, dp(11))
    }

    private fun rounded(color: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
    }

    private fun roundedWithStroke(color: Int, stroke: Int, radius: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = radius.toFloat()
        setStroke(dp(1), stroke)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun showMoreMenu(anchor: View) {
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 1, 0, tr("switch_language"))
        popup.menu.add(0, 2, 1, tr("check_updates"))
        popup.menu.add(0, 3, 2, tr("update_channel"))
        val autoCheckEnabled = preferences.getBoolean("auto_update_check", true)
        popup.menu.add(0, 4, 3, tr("toggle_auto_updates", tr(if (autoCheckEnabled) "on" else "off")))
        popup.menu.add(0, 5, 4, tr("about"))
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                1 -> toggleLanguage()
                2 -> checkForUpdates(silent = false)
                3 -> showUpdateChannelDialog()
                4 -> {
                    val next = !preferences.getBoolean("auto_update_check", true)
                    preferences.edit().putBoolean("auto_update_check", next).apply()
                    showToast(tr("auto_updates_changed", tr(if (next) "on" else "off")))
                }
                5 -> showAboutDialog()
            }
            true
        }
        popup.show()
    }

    private fun toggleLanguage() {
        val next = if (currentLanguage == "bn") "en" else "bn"
        preferences.edit().putString("language", next).apply()
        recreate()
    }

    private fun showUpdateChannelDialog() {
        val keys = arrayOf("stable", "latest", "beta", "alpha")
        val labels = arrayOf(tr("channel_stable"), tr("channel_latest"), tr("channel_beta"), tr("channel_alpha"))
        val selected = keys.indexOf(preferences.getString("update_channel", "stable")).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle(tr("update_channel"))
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                preferences.edit().putString("update_channel", keys[which]).apply()
                dialog.dismiss()
                showToast(tr("channel_saved", labels[which]))
            }
            .setNegativeButton(tr("cancel"), null)
            .show()
    }

    private fun showAboutDialog() {
        AlertDialog.Builder(this)
            .setTitle("iNWEB Editorᴾᴿᴼ")
            .setMessage(
                "${tr("version_label")}: ${BuildConfig.VERSION_NAME}\n" +
                    "${tr("package_label")}: com.inweb.editor.pro\n" +
                    "${tr("developer")}: ᥫᩣ🆈🅾🆄🆁◇🆂🅰🅼🅸◇🅱🅳ᴾᴿᴼシ\n\n" +
                    "${tr("source_label")}: ${BuildConfig.UPDATE_REPO_URL}"
            )
            .setPositiveButton(tr("open_github")) { _, _ -> openExternalUrl(BuildConfig.UPDATE_REPO_URL) }
            .setNegativeButton(tr("close"), null)
            .show()
    }

    private fun checkForUpdates(silent: Boolean) {
        val selectedChannel = preferences.getString("update_channel", "stable") ?: "stable"
        thread(name = "inweb-update-check") {
            var bestRelease: ReleaseInfo? = null
            var errorMessage: String? = null
            var connection: HttpURLConnection? = null
            try {
                connection = (URL(BuildConfig.UPDATE_API_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("Accept", "application/vnd.github+json")
                    setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
                    setRequestProperty("User-Agent", "iNWEB-Editor-Android")
                }
                val status = connection.responseCode
                if (status != HttpURLConnection.HTTP_OK) {
                    errorMessage = "HTTP $status"
                } else {
                    val body = connection.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                    val releases = JSONArray(body)
                    val current = parseVersion(BuildConfig.VERSION_NAME)
                    for (index in 0 until releases.length()) {
                        val item = releases.optJSONObject(index) ?: continue
                        if (item.optBoolean("draft", false)) continue
                        val tag = item.optString("tag_name", "")
                        val version = parseVersion(tag) ?: continue
                        if (!eligibleForChannel(version, selectedChannel)) continue
                        if (current != null && compareVersions(version, current) <= 0) continue
                        val candidate = ReleaseInfo(
                            tag = tag,
                            name = item.optString("name", tag).ifBlank { tag },
                            url = item.optString("html_url", BuildConfig.UPDATE_REPO_URL),
                            version = version
                        )
                        if (bestRelease == null || compareVersions(candidate.version, bestRelease!!.version) > 0) {
                            bestRelease = candidate
                        }
                    }
                }
            } catch (exception: Exception) {
                errorMessage = exception.message ?: exception.javaClass.simpleName
            } finally {
                connection?.disconnect()
            }

            val releaseResult = bestRelease
            val errorResult = errorMessage
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (releaseResult != null) {
                    showUpdateAvailable(releaseResult)
                } else if (!silent) {
                    if (errorResult != null) {
                        AlertDialog.Builder(this)
                            .setTitle(tr("updates_unavailable"))
                            .setMessage(tr("updates_unavailable_message", errorResult))
                            .setPositiveButton(tr("close"), null)
                            .show()
                    } else {
                        showToast(tr("no_updates"))
                    }
                }
            }
        }
    }

    private fun parseVersion(raw: String): ParsedVersion? {
        val normalized = raw.trim().removePrefix("v")
        val match = Regex("^(\\d+)\\.(\\d+)\\.(\\d+)(?:-(alpha|beta|latest)\\.(\\d+))?$")
            .matchEntire(normalized) ?: return null
        val stageRank = when (match.groupValues[4]) {
            "alpha" -> 0
            "beta" -> 1
            "latest" -> 2
            else -> 3
        }
        return try {
            ParsedVersion(
                major = match.groupValues[1].toInt(),
                minor = match.groupValues[2].toInt(),
                patch = match.groupValues[3].toInt(),
                stageRank = stageRank,
                revision = match.groupValues[5].ifBlank { "0" }.toInt()
            )
        } catch (_: NumberFormatException) {
            null
        }
    }

    private fun eligibleForChannel(version: ParsedVersion, channel: String): Boolean {
        val minimumRank = when (channel) {
            "alpha" -> 0
            "beta" -> 1
            "latest" -> 2
            else -> 3
        }
        return version.stageRank >= minimumRank
    }

    private fun compareVersions(left: ParsedVersion, right: ParsedVersion): Int {
        if (left.major != right.major) return left.major.compareTo(right.major)
        if (left.minor != right.minor) return left.minor.compareTo(right.minor)
        if (left.patch != right.patch) return left.patch.compareTo(right.patch)
        if (left.stageRank != right.stageRank) return left.stageRank.compareTo(right.stageRank)
        return left.revision.compareTo(right.revision)
    }

    private fun showUpdateAvailable(release: ReleaseInfo) {
        AlertDialog.Builder(this)
            .setTitle(tr("update_available"))
            .setMessage("${release.name}\n${tr("installed_version")}: ${BuildConfig.VERSION_NAME}\n${tr("available_version")}: ${release.tag}\n\n${tr("update_install_note")}")
            .setPositiveButton(tr("open_release")) { _, _ -> openExternalUrl(release.url) }
            .setNegativeButton(tr("later"), null)
            .show()
    }

    private fun openExternalUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: Exception) {
            showToast(tr("cannot_open_link"))
        }
    }

    private fun showNewFileTypeDialog() {
        val labels = arrayOf(tr("markdown_file"), tr("text_file"))
        AlertDialog.Builder(this)
            .setTitle(tr("choose_file_type"))
            .setItems(labels) { _, which ->
                promptNewFileName(if (which == 0) ".md" else ".txt")
            }
            .setNegativeButton(tr("cancel"), null)
            .show()
    }

    private fun promptNewFileName(extension: String) {
        val input = EditText(this).apply {
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            hint = if (extension == ".md") "notes.md" else "notes.txt"
            setText(if (extension == ".md") "notes.md" else "notes.txt")
            setSelection(text.length)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(tr("file_name"))
            .setMessage(tr("file_name_hint"))
            .setView(input)
            .setNegativeButton(tr("cancel"), null)
            .setPositiveButton(tr("continue"), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = normalizeFileName(input.text.toString(), extension)
                if (name.isBlank()) {
                    input.error = tr("invalid_file_name")
                } else {
                    dialog.dismiss()
                    chooseNewFileDestination(name, extension)
                }
            }
        }
        dialog.show()
    }

    private fun normalizeFileName(raw: String, extension: String): String {
        val cleaned = raw.trim().replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
        val base = cleaned.substringBeforeLast('.', cleaned).trim().ifBlank {
            if (extension == ".md") "notes" else "notes"
        }
        return "$base$extension"
    }

    private fun chooseNewFileDestination(name: String, extension: String) {
        AlertDialog.Builder(this)
            .setTitle(tr("save_location"))
            .setItems(arrayOf(tr("app_storage"), tr("device_storage"))) { _, which ->
                if (which == 0) createPrivateDocument(name) else createDeviceDocument(name, extension, saveAs = false)
            }
            .setNegativeButton(tr("cancel"), null)
            .show()
    }

    private fun createPrivateDocument(name: String) {
        val file = File(privateDocsDirectory(), name)
        if (file.exists()) {
            AlertDialog.Builder(this)
                .setTitle(tr("file_exists"))
                .setMessage(tr("overwrite_confirm", name))
                .setNegativeButton(tr("cancel"), null)
                .setPositiveButton(tr("overwrite")) { _, _ -> openNewPrivateDocument(file) }
                .show()
        } else {
            openNewPrivateDocument(file)
        }
    }

    private fun openNewPrivateDocument(file: File) {
        try {
            file.parentFile?.mkdirs()
            file.writeText("", StandardCharsets.UTF_8)
            currentLocalFile = file
            currentUri = null
            currentFileName = file.name
            documentText = ""
            isMarkdownDocument = file.extension.equals("md", true)
            isDirty = false
            buildEditorScreen()
        } catch (exception: Exception) {
            showToast(tr("save_failed", exception.message ?: ""))
        }
    }

    private fun createDeviceDocument(name: String, extension: String, saveAs: Boolean) {
        pendingCreateName = name
        pendingCreateIsSaveAs = saveAs
        pendingCreateContent = if (saveAs) currentText() else ""
        launchCreateDocument(name, extension)
    }

    private fun launchCreateDocument(name: String, extension: String) {
        val mimeType = if (extension == ".md") "text/markdown" else "text/plain"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = mimeType
            putExtra(Intent.EXTRA_TITLE, name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, REQUEST_CREATE)
        } catch (_: Exception) {
            showToast(tr("file_picker_unavailable"))
        }
    }

    private fun openFromDevice() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "text/markdown", "text/x-markdown"))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, REQUEST_OPEN)
        } catch (_: Exception) {
            showToast(tr("file_picker_unavailable"))
        }
    }

    @Deprecated("Deprecated in Android, kept for API 26 compatibility")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) {
            if (requestCode == REQUEST_CREATE) {
                pendingCreateName = ""
                pendingCreateContent = ""
                pendingCreateIsSaveAs = false
                afterPendingSave = null
            }
            return
        }
        val uri = data.data ?: return
        when (requestCode) {
            REQUEST_OPEN -> openDeviceUri(uri, data.flags)
            REQUEST_CREATE -> finishCreateDeviceDocument(uri, data.flags)
        }
    }

    private fun openDeviceUri(uri: Uri, flags: Int) {
        val name = queryDisplayName(uri) ?: ""
        if (!isSupportedFileName(name)) {
            AlertDialog.Builder(this)
                .setTitle(tr("unsupported_file"))
                .setMessage(tr("supported_files_only"))
                .setPositiveButton(tr("close"), null)
                .show()
            return
        }
        persistUriPermission(uri, flags)
        try {
            val text = contentResolver.openInputStream(uri)?.use { readLimited(it) }
                ?: throw IOException("Could not open the selected file")
            currentUri = uri
            currentLocalFile = null
            currentFileName = name
            documentText = text
            isMarkdownDocument = fileExtension(name) == ".md"
            isDirty = false
            buildEditorScreen()
        } catch (exception: Exception) {
            showToast(tr("open_failed", exception.message ?: ""))
        }
    }

    private fun finishCreateDeviceDocument(uri: Uri, flags: Int) {
        val actualName = queryDisplayName(uri) ?: pendingCreateName
        if (!isSupportedFileName(actualName)) {
            showToast(tr("unsupported_file_choose_again"))
            pendingCreateName = ""
            pendingCreateContent = ""
            pendingCreateIsSaveAs = false
            afterPendingSave = null
            return
        }
        persistUriPermission(uri, flags)
        try {
            val content = pendingCreateContent
            contentResolver.openOutputStream(uri, "wt")?.use { it.write(content.toByteArray(StandardCharsets.UTF_8)) }
                ?: throw IOException("Could not save the selected file")

            currentUri = uri
            currentLocalFile = null
            currentFileName = actualName
            documentText = content
            isMarkdownDocument = fileExtension(actualName) == ".md"
            isDirty = false
            val wasSaveAs = pendingCreateIsSaveAs
            pendingCreateName = ""
            pendingCreateContent = ""
            pendingCreateIsSaveAs = false
            if (wasSaveAs) {
                updateEditorHeader()
                renderPreviewNow()
                showToast(tr("saved"))
                afterPendingSave?.invoke()
                afterPendingSave = null
            } else {
                buildEditorScreen()
            }
        } catch (exception: Exception) {
            showToast(tr("save_failed", exception.message ?: ""))
        }
    }

    private fun persistUriPermission(uri: Uri, flags: Int) {
        val grantFlags = flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        if (grantFlags != 0) {
            try {
                contentResolver.takePersistableUriPermission(uri, grantFlags)
            } catch (_: SecurityException) {
                // Some providers issue temporary grants only; the current editor session still works.
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? {
        return try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun readLimited(input: java.io.InputStream): String {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_FILE_BYTES) throw IOException(tr("file_too_large"))
            output.write(buffer, 0, count)
        }
        return String(output.toByteArray(), StandardCharsets.UTF_8)
    }

    private fun showSaveAsDialog() {
        AlertDialog.Builder(this)
            .setTitle(tr("save_copy_to"))
            .setItems(arrayOf(tr("device_storage"), tr("app_storage"))) { _, which ->
                if (which == 0) {
                    val extension = if (isMarkdownDocument) ".md" else ".txt"
                    val proposed = currentFileName.ifBlank { "notes$extension" }
                    createDeviceDocument(proposed, extension, saveAs = true)
                } else {
                    promptPrivateSaveCopy()
                }
            }
            .setNegativeButton(tr("cancel")) { _, _ -> afterPendingSave = null }
            .setOnCancelListener { afterPendingSave = null }
            .show()
    }

    private fun promptPrivateSaveCopy() {
        val extension = if (isMarkdownDocument) ".md" else ".txt"
        val input = EditText(this).apply {
            setSingleLine(true)
            inputType = android.text.InputType.TYPE_CLASS_TEXT
            setText(currentFileName.ifBlank { "notes$extension" })
            setSelection(text.length)
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(tr("save_copy_to_app"))
            .setView(input)
            .setNegativeButton(tr("cancel"), null)
            .setPositiveButton(tr("save"), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = normalizeFileName(input.text.toString(), extension)
                if (name.isBlank()) {
                    input.error = tr("invalid_file_name")
                } else {
                    dialog.dismiss()
                    writePrivateCopy(name)
                }
            }
        }
        dialog.show()
    }

    private fun writePrivateCopy(name: String) {
        val file = File(privateDocsDirectory(), name)
        if (file.exists()) {
            AlertDialog.Builder(this)
                .setTitle(tr("file_exists"))
                .setMessage(tr("overwrite_confirm", name))
                .setNegativeButton(tr("cancel"), null)
                .setPositiveButton(tr("overwrite")) { _, _ -> savePrivateCopy(file) }
                .show()
        } else {
            savePrivateCopy(file)
        }
    }

    private fun savePrivateCopy(file: File) {
        try {
            file.writeText(currentText(), StandardCharsets.UTF_8)
            currentLocalFile = file
            currentUri = null
            currentFileName = file.name
            isDirty = false
            documentText = currentText()
            updateEditorHeader()
            renderPreviewNow()
            showToast(tr("saved"))
            val callback = afterPendingSave
            afterPendingSave = null
            callback?.invoke()
        } catch (exception: Exception) {
            showToast(tr("save_failed", exception.message ?: ""))
        }
    }

    private fun saveCurrent(onSaved: (() -> Unit)? = null) {
        val content = currentText()
        try {
            when {
                currentLocalFile != null -> currentLocalFile!!.writeText(content, StandardCharsets.UTF_8)
                currentUri != null -> contentResolver.openOutputStream(currentUri!!, "wt")?.use {
                    it.write(content.toByteArray(StandardCharsets.UTF_8))
                } ?: throw IOException("Could not open the file for saving")
                else -> {
                    afterPendingSave = onSaved
                    showSaveAsDialog()
                    return
                }
            }
            documentText = content
            isDirty = false
            updateEditorHeader()
            showToast(tr("saved"))
            onSaved?.invoke()
        } catch (exception: Exception) {
            showToast(tr("save_failed", exception.message ?: ""))
        }
    }

    private fun currentText(): String = editorView?.text?.toString() ?: documentText

    private fun requestLeaveEditor(afterLeave: () -> Unit) {
        if (!isDirty) {
            afterLeave()
            return
        }
        AlertDialog.Builder(this)
            .setTitle(tr("unsaved_title"))
            .setMessage(tr("unsaved_message"))
            .setPositiveButton(tr("save")) { _, _ -> saveCurrent(afterLeave) }
            .setNegativeButton(tr("discard")) { _, _ -> afterLeave() }
            .setNeutralButton(tr("cancel"), null)
            .show()
    }

    private fun showHomeScreen() {
        previewRunnable?.let(uiHandler::removeCallbacks)
        previewView?.let {
            it.stopLoading()
            it.destroy()
        }
        previewView = null
        editorView = null
        isEditorOpen = false
        buildHomeScreen()
    }

    private fun openLocalFile(file: File) {
        if (!isSupportedFileName(file.name)) {
            showToast(tr("supported_files_only"))
            return
        }
        try {
            if (file.length() > MAX_FILE_BYTES) throw IOException(tr("file_too_large"))
            currentLocalFile = file
            currentUri = null
            currentFileName = file.name
            documentText = file.readText(StandardCharsets.UTF_8)
            isMarkdownDocument = fileExtension(file.name) == ".md"
            isDirty = false
            buildEditorScreen()
        } catch (exception: Exception) {
            showToast(tr("open_failed", exception.message ?: ""))
        }
    }

    private fun confirmDelete(file: File) {
        AlertDialog.Builder(this)
            .setTitle(tr("delete_file"))
            .setMessage(tr("delete_confirm", file.name))
            .setNegativeButton(tr("cancel"), null)
            .setPositiveButton(tr("delete")) { _, _ ->
                if (file.delete()) {
                    showToast(tr("deleted"))
                    buildHomeScreen()
                } else showToast(tr("delete_failed"))
            }
            .show()
    }

    private fun privateDocsDirectory(): File = File(filesDir, "documents").apply { mkdirs() }

    private fun fileExtension(name: String): String = "." + name.substringAfterLast('.', "").lowercase(Locale.ROOT)

    private fun isSupportedFileName(name: String): Boolean = fileExtension(name) in setOf(".txt", ".md")

    private fun formatModified(millis: Long): String {
        val date = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(millis))
        return "${tr("edited")}: $date"
    }

    private fun showToast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun tr(key: String, vararg args: Any): String {
        val bn = currentLanguage == "bn"
        val template = if (bn) bnStrings[key] else enStrings[key]
        val resolved = template ?: enStrings[key] ?: key
        return if (args.isEmpty()) resolved else String.format(Locale.ROOT, resolved, *args)
    }

    private val enStrings = mapOf(
        "more" to "More options",
        "workspace_label" to "A focused writing space",
        "home_title" to "Write. Preview. Create.",
        "home_description" to "A simple offline editor for plain text and Markdown. Your files stay on your device.",
        "new_file" to "Create a new file",
        "open_device" to "Open from device storage",
        "private_files" to "App files",
        "only_this_app" to "Private to this app",
        "empty_title" to "Your workspace is ready",
        "empty_hint" to "Create a .txt or .md file, or open one from your device.",
        "developer" to "Developer",
        "package_label" to "Package",
        "save" to "Save",
        "back" to "Back",
        "new_short" to "New",
        "open_short" to "Open",
        "save_as" to "Save as",
        "editor_hint" to "Start writing…",
        "editor_panel" to "EDITOR",
        "preview_panel" to "LIVE PREVIEW",
        "app_storage_location" to "Saved in app storage",
        "device_storage_location" to "Device file",
        "unsaved_location" to "Not saved yet",
        "switch_language" to "Switch language · বাংলা / English",
        "check_updates" to "Check for updates",
        "update_channel" to "Update channel",
        "toggle_auto_updates" to "Automatic update checks: %s",
        "auto_updates_changed" to "Automatic update checks are now %s.",
        "on" to "on",
        "off" to "off",
        "about" to "About",
        "channel_stable" to "Stable",
        "channel_latest" to "Latest",
        "channel_beta" to "Beta",
        "channel_alpha" to "Alpha",
        "channel_saved" to "Update channel: %s",
        "version_label" to "Version",
        "source_label" to "Source",
        "open_github" to "Open GitHub",
        "close" to "Close",
        "updates_unavailable" to "Updates unavailable",
        "updates_unavailable_message" to "The public update feed could not be reached (%s). The source repository may still be private or may not have a release yet.",
        "no_updates" to "You are using the latest version for this channel.",
        "update_available" to "Update available",
        "installed_version" to "Installed",
        "available_version" to "Available",
        "update_install_note" to "Android will ask you to confirm before installing. This app cannot silently install an APK.",
        "open_release" to "View release",
        "later" to "Later",
        "cannot_open_link" to "Could not open the link.",
        "choose_file_type" to "Choose a file type",
        "markdown_file" to "Markdown (.md)",
        "text_file" to "Plain text (.txt)",
        "file_name" to "Name your file",
        "file_name_hint" to "Only .txt and .md files are supported.",
        "continue" to "Continue",
        "invalid_file_name" to "Enter a valid file name.",
        "save_location" to "Choose where to save",
        "app_storage" to "App storage",
        "device_storage" to "Choose a device location",
        "file_exists" to "File already exists",
        "overwrite_confirm" to "Overwrite %s?",
        "overwrite" to "Overwrite",
        "file_picker_unavailable" to "No compatible file picker is available.",
        "unsupported_file" to "Unsupported file",
        "supported_files_only" to "Only .txt and .md files can be opened.",
        "unsupported_file_choose_again" to "Choose a file name ending in .txt or .md and try again.",
        "open_failed" to "Could not open the file: %s",
        "save_failed" to "Could not save the file: %s",
        "file_too_large" to "Files larger than 2 MB are not supported in this version.",
        "save_copy_to" to "Save a copy to…",
        "save_copy_to_app" to "Save a copy in app storage",
        "saved" to "Saved",
        "unsaved_title" to "Unsaved changes",
        "unsaved_message" to "Save your changes before leaving this file?",
        "discard" to "Discard",
        "cancel" to "Cancel",
        "delete_file" to "Delete file?",
        "delete_confirm" to "Delete %s from app storage?",
        "delete" to "Delete",
        "deleted" to "File deleted.",
        "delete_failed" to "Could not delete the file.",
        "edited" to "Modified"
    )

    private val bnStrings = mapOf(
        "more" to "আরও বিকল্প",
        "workspace_label" to "মনোযোগ দিয়ে লেখার জায়গা",
        "home_title" to "লিখুন। প্রিভিউ দেখুন। তৈরি করুন।",
        "home_description" to "সাধারণ টেক্সট ও Markdown-এর হালকা অফলাইন এডিটর। আপনার ফাইল ডিভাইসেই থাকে।",
        "new_file" to "নতুন ফাইল তৈরি করুন",
        "open_device" to "ডিভাইস থেকে ফাইল খুলুন",
        "private_files" to "অ্যাপের ফাইল",
        "only_this_app" to "শুধু এই অ্যাপে",
        "empty_title" to "আপনার workspace প্রস্তুত",
        "empty_hint" to ".txt বা .md ফাইল তৈরি করুন, অথবা ডিভাইস থেকে খুলুন।",
        "developer" to "ডেভেলপার",
        "package_label" to "প্যাকেজ",
        "save" to "সেভ",
        "back" to "ফিরে যান",
        "new_short" to "নতুন",
        "open_short" to "খুলুন",
        "save_as" to "অন্য নামে সেভ",
        "editor_hint" to "লেখা শুরু করুন…",
        "editor_panel" to "এডিটর",
        "preview_panel" to "লাইভ প্রিভিউ",
        "app_storage_location" to "অ্যাপ স্টোরেজে সেভ",
        "device_storage_location" to "ডিভাইসের ফাইল",
        "unsaved_location" to "এখনো সেভ হয়নি",
        "switch_language" to "ভাষা বদলান · বাংলা / English",
        "check_updates" to "আপডেট খুঁজুন",
        "update_channel" to "আপডেট চ্যানেল",
        "toggle_auto_updates" to "স্বয়ংক্রিয় আপডেট পরীক্ষা: %s",
        "auto_updates_changed" to "স্বয়ংক্রিয় আপডেট পরীক্ষা এখন %s।",
        "on" to "চালু",
        "off" to "বন্ধ",
        "about" to "অ্যাপ সম্পর্কে",
        "channel_stable" to "Stable",
        "channel_latest" to "Latest",
        "channel_beta" to "Beta",
        "channel_alpha" to "Alpha",
        "channel_saved" to "আপডেট চ্যানেল: %s",
        "version_label" to "ভার্সন",
        "source_label" to "সোর্স",
        "open_github" to "GitHub খুলুন",
        "close" to "বন্ধ করুন",
        "updates_unavailable" to "আপডেট পাওয়া যায়নি",
        "updates_unavailable_message" to "Public update feed-এ পৌঁছানো যায়নি (%s)। Source repository private হতে পারে বা এখনো release না-ও থাকতে পারে।",
        "no_updates" to "এই চ্যানেলের সর্বশেষ ভার্সন আপনার কাছে আছে।",
        "update_available" to "নতুন আপডেট আছে",
        "installed_version" to "ইনস্টল করা",
        "available_version" to "নতুন ভার্সন",
        "update_install_note" to "ইনস্টলের আগে Android আপনার নিশ্চিতকরণ চাইবে। অ্যাপ নীরবে APK ইনস্টল করতে পারে না।",
        "open_release" to "Release দেখুন",
        "later" to "পরে",
        "cannot_open_link" to "লিংকটি খোলা যায়নি।",
        "choose_file_type" to "ফাইলের ধরন বেছে নিন",
        "markdown_file" to "Markdown (.md)",
        "text_file" to "সাধারণ টেক্সট (.txt)",
        "file_name" to "ফাইলের নাম দিন",
        "file_name_hint" to "শুধু .txt ও .md ফাইল সমর্থিত।",
        "continue" to "এগিয়ে যান",
        "invalid_file_name" to "সঠিক ফাইলের নাম লিখুন।",
        "save_location" to "কোথায় সেভ করবেন",
        "app_storage" to "অ্যাপ স্টোরেজ",
        "device_storage" to "ডিভাইসের জায়গা বেছে নিন",
        "file_exists" to "এই নামে ফাইল আছে",
        "overwrite_confirm" to "%s-এর ওপর লিখবেন?",
        "overwrite" to "ওভাররাইট",
        "file_picker_unavailable" to "সামঞ্জস্যপূর্ণ ফাইল পিকার পাওয়া যায়নি।",
        "unsupported_file" to "অসমর্থিত ফাইল",
        "supported_files_only" to "শুধু .txt ও .md ফাইল খোলা যাবে।",
        "unsupported_file_choose_again" to ".txt বা .md দিয়ে শেষ হয় এমন নাম বেছে আবার চেষ্টা করুন।",
        "open_failed" to "ফাইল খোলা যায়নি: %s",
        "save_failed" to "ফাইল সেভ করা যায়নি: %s",
        "file_too_large" to "এই সংস্করণে ২ MB-এর বড় ফাইল সমর্থিত নয়।",
        "save_copy_to" to "কপি সেভ করুন…",
        "save_copy_to_app" to "অ্যাপ স্টোরেজে কপি সেভ",
        "saved" to "সেভ হয়েছে",
        "unsaved_title" to "সেভ না-করা পরিবর্তন",
        "unsaved_message" to "ফাইল ছাড়ার আগে পরিবর্তনগুলো সেভ করবেন?",
        "discard" to "ফেলে দিন",
        "cancel" to "বাতিল",
        "delete_file" to "ফাইল মুছবেন?",
        "delete_confirm" to "অ্যাপ স্টোরেজ থেকে %s মুছবেন?",
        "delete" to "মুছুন",
        "deleted" to "ফাইল মুছে ফেলা হয়েছে।",
        "delete_failed" to "ফাইল মুছতে পারিনি।",
        "edited" to "পরিবর্তিত"
    )
}
