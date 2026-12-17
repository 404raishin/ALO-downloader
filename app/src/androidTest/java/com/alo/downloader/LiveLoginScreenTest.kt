package com.alo.downloader

import android.Manifest
import android.content.ContentValues
import android.provider.MediaStore
import androidx.activity.compose.setContent
import android.graphics.Bitmap
import android.util.Log
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.GrantPermissionRule
import com.alo.downloader.core.model.Platform
import com.alo.downloader.ui.accounts.WebLoginScreen
import com.alo.downloader.ui.theme.AloTheme
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.FixMethodOrder
import org.junit.runners.MethodSorters
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Opens the real login screen for a few sites, waits, logs whether a problem card showed up
 * and saves a screenshot to Download/ALO-shots (kept after the app is removed), which CI uploads. Only runs
 * with `liveSites=true`.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LiveLoginScreenTest {
    private val compose = createAndroidComposeRule<MainActivity>()

    @get:Rule
    val rules: RuleChain = RuleChain
        .outerRule(GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS))
        .around(compose)

    @Before
    fun onlyWhenAsked() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("liveSites") == "true")
    }

    private val problemTexts = listOf(
        "too many requests", "refused to show", "has a problem right now", "answered with error",
        "didn't load", "came up empty",
    )

    private fun open(platform: Platform, label: String = platform.id) {
        compose.runOnUiThread {
            compose.activity.setContent { AloTheme { WebLoginScreen(platform = platform, onDone = {}) } }
        }
        compose.waitForIdle()
        compose.onAllNodesWithText("I understand").fetchSemanticsNodes().let {
            if (it.isNotEmpty()) compose.onAllNodesWithText("I understand")[0].performClick()
        }
        // Long enough for the page, its scripts and the blank check.
        Thread.sleep(25_000)
        compose.waitForIdle()
        val shown = problemTexts.filter { t ->
            compose.onAllNodes(hasText(t, substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty()
        }
        Log.i(TAG, "##### SCREEN ${label} | problem card: ${shown.ifEmpty { listOf("none") }}")
        describeWebViews(label)
        shot(label)
    }

    private fun shot(name: String) {
        val bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot() ?: return
        // A rough "is anything drawn" check for the lower part of the screen, where the page is.
        val colors = HashSet<Int>()
        for (y in (bitmap.height * 45 / 100) until bitmap.height step 12) {
            for (x in 0 until bitmap.width step 12) colors += bitmap.getPixel(x, y) and 0xF0F0F0
        }
        Log.i(TAG, "##### SCREEN $name | distinct colours in the page area: ${colors.size}")
        asciiShot(name, bitmap)
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, "$name.png")
            put(MediaStore.Downloads.MIME_TYPE, "image/png")
            put(MediaStore.Downloads.RELATIVE_PATH, "Download/ALO-shots")
        }
        val resolver = Fixtures.context.contentResolver
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return
        resolver.openOutputStream(uri)?.use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun findWebViews(): List<android.webkit.WebView> {
        val found = mutableListOf<android.webkit.WebView>()
        fun walk(v: android.view.View) {
            if (v is android.webkit.WebView) found += v
            if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(compose.activity.window.decorView)
        return found
    }

    private fun describeWebViews(name: String) {
        compose.runOnUiThread {
            val found = findWebViews()
            if (found.isEmpty()) Log.i(TAG, "##### SCREEN $name | no WebView in the window")
            found.forEach { wv ->
                wv.evaluateJavascript(PAINT_JS) { Log.i(TAG, "##### SCREEN $name | paint $it") }
                runCatching {
                    val bmp = Bitmap.createBitmap(wv.width, wv.height, Bitmap.Config.ARGB_8888)
                    wv.draw(android.graphics.Canvas(bmp))
                    asciiShot("$name-draw", bmp)
                }.onFailure { Log.i(TAG, "##### SCREEN $name | draw failed $it") }
                val loc = IntArray(2).also { wv.getLocationOnScreen(it) }
                Log.i(
                    TAG,
                    "##### SCREEN $name | WebView ${wv.width}x${wv.height} at ${loc[0]},${loc[1]} shown=${wv.isShown} " +
                        "alpha=${wv.alpha} layer=${wv.layerType} hw=${wv.isHardwareAccelerated} progress=${wv.progress} " +
                        "contentHeight=${wv.contentHeight} url=${wv.url}",
                )
            }
        }
    }

    /** A coarse picture of the screen in the log, so a blank area shows without the PNG. */
    private fun asciiShot(name: String, bitmap: Bitmap) {
        val ramp = " .:-=+*#%@"
        val cols = 54
        val rows = 40
        for (r in 0 until rows) {
            val y = r * bitmap.height / rows
            val line = StringBuilder()
            for (c in 0 until cols) {
                val p = bitmap.getPixel(c * bitmap.width / cols, y)
                val lum = (0.3 * ((p shr 16) and 255) + 0.59 * ((p shr 8) and 255) + 0.11 * (p and 255)) / 255.0
                line.append(ramp[((1 - lum) * (ramp.length - 1)).toInt().coerceIn(0, ramp.length - 1)])
            }
            Log.i(TAG, "##### ART $name " + r.toString().padStart(2, '0') + " |" + line + "|")
        }
    }

    // Name order: a1 shows the first-time "use a secondary account" dialog, a2 no longer does.
    @Test fun a1_instagramFirstTime() = open(Platform.INSTAGRAM, "instagram-first")
    @Test fun a2_instagramAgain() = open(Platform.INSTAGRAM, "instagram-again")
    @Test fun a3_instagramStockUserAgent() {
        open(Platform.INSTAGRAM, "instagram-stock-ua-before")
        compose.runOnUiThread {
            val wv = findWebViews().first()
            com.alo.downloader.ui.accounts.LoginWebView.useStockUserAgent(wv)
            wv.loadUrl(Platform.INSTAGRAM.loginUrl!!)
        }
        Thread.sleep(25_000)
        compose.waitForIdle()
        describeWebViews("instagram-stock-ua")
        shot("instagram-stock-ua")
    }

    // Same page with html and body stretched to the viewport.
    @Test fun a4_instagramFullHeightRoot() {
        open(Platform.INSTAGRAM, "instagram-fullheight-before")
        compose.runOnUiThread {
            findWebViews().first().evaluateJavascript(
                "(function(){var s=document.createElement('style');s.textContent='html,body{height:100%!important}';document.head.appendChild(s)})()", null)
        }
        Thread.sleep(3_000)
        compose.waitForIdle()
        describeWebViews("instagram-fullheight")
        shot("instagram-fullheight")
    }

    // Same page without the wide viewport / overview mode settings.
    @Test fun a5_instagramNoWideViewport() {
        open(Platform.INSTAGRAM, "instagram-nowide-before")
        compose.runOnUiThread {
            val wv = findWebViews().first()
            wv.settings.useWideViewPort = false
            wv.settings.loadWithOverviewMode = false
            wv.loadUrl(Platform.INSTAGRAM.loginUrl!!)
        }
        Thread.sleep(25_000)
        compose.waitForIdle()
        describeWebViews("instagram-nowide")
        shot("instagram-nowide")
    }

    @Test fun b_x() = open(Platform.X)

    companion object {
        /** Lets the test draw the whole WebView into a bitmap, to see what the page itself painted. */
        @JvmStatic @org.junit.BeforeClass fun slowDraw() = android.webkit.WebView.enableSlowWholeDocumentDraw()

        private const val TAG = "ALO-LIVE"

        /** Why something in the DOM might not be visible: size, opacity and what covers it. */
        private const val PAINT_JS = """(function(){
            var i=document.querySelector('input'); var o={text:document.body.innerText.replace(/\s+/g,' ').slice(0,200),ua:navigator.userAgent,vw:innerWidth,vh:innerHeight,dpr:devicePixelRatio,
              ready:document.readyState,vis:document.visibilityState,
              bodyBg:getComputedStyle(document.body).backgroundColor,htmlBg:getComputedStyle(document.documentElement).backgroundColor,
              scrollH:document.documentElement.scrollHeight};
            if(i){var r=i.getBoundingClientRect();o.input=[Math.round(r.x),Math.round(r.y),Math.round(r.width),Math.round(r.height)];
              var chain=[];for(var e=i;e&&e!==document;e=e.parentElement){var c=getComputedStyle(e);
                if(c.opacity!=='1'||c.visibility!=='visible'||c.display==='none'||c.transform!=='none'||c.filter!=='none'||c.clipPath!=='none')
                  chain.push((e.tagName+'.'+(e.className||'').toString().slice(0,30))+' op='+c.opacity+' vis='+c.visibility+' disp='+c.display+' tf='+c.transform.slice(0,30)+' filter='+c.filter+' clip='+c.clipPath.slice(0,20));}
              o.hidden=chain;var t=document.elementFromPoint(r.x+r.width/2,r.y+r.height/2);
              o.inputPe=getComputedStyle(i).pointerEvents;o.inputColor=getComputedStyle(i).color;
              o.atInput=t?(t.tagName+'.'+(t.className||'').toString().slice(0,40)):null;}
            o.fixed=[].slice.call(document.querySelectorAll('body *')).filter(function(e){var c=getComputedStyle(e);return (c.position==='fixed')&&e.getBoundingClientRect().height>200}).slice(0,5)
              .map(function(e){var c=getComputedStyle(e);return e.tagName+'.'+(e.className||'').toString().slice(0,30)+' bg='+c.backgroundColor+' z='+c.zIndex+' op='+c.opacity});
            o.pseudo=[document.documentElement,document.body].map(function(e){return ['::before','::after'].map(function(p){var c=getComputedStyle(e,p);
              return e.tagName+p+' content='+c.content+' pos='+c.position+' bg='+c.backgroundColor+' z='+c.zIndex+' h='+c.height+' disp='+c.display}).join(' | ')});
            o.htmlStyle=document.documentElement.getAttribute('style');o.bodyStyle=document.body.getAttribute('style');
            o.bodyPe=getComputedStyle(document.body).pointerEvents;o.bodyH=document.body.getBoundingClientRect().height;
            o.top=[].slice.call(document.body.children).map(function(e){var r=e.getBoundingClientRect();var c=getComputedStyle(e);
              return e.tagName+'#'+e.id+'.'+(e.className||'').toString().slice(0,25)+' '+Math.round(r.width)+'x'+Math.round(r.height)+' pe='+c.pointerEvents+' op='+c.opacity+' vis='+c.visibility}).slice(0,8);
            if(i){var deep=[];for(var e=i;e;e=e.parentElement){var c=getComputedStyle(e);
                if(e.inert||e.hasAttribute('inert')||e.hasAttribute('aria-hidden')||(c.contentVisibility&&c.contentVisibility!=='visible')||c.overflow==='hidden'&&e.getBoundingClientRect().height<2)
                  deep.push(e.tagName+'#'+e.id+' inert='+e.inert+' aria-hidden='+e.getAttribute('aria-hidden')+' cv='+c.contentVisibility+' h='+Math.round(e.getBoundingClientRect().height)+' ov='+c.overflow);}
              o.deep=deep;
              var chain2=[];for(var e=i;e&&e!==document.documentElement;e=e.parentElement){var c=getComputedStyle(e);var h=e.getBoundingClientRect().height;
                chain2.push(e.tagName+' h='+Math.round(h)+' css='+c.height+' min='+c.minHeight+' max='+c.maxHeight+' pos='+c.position+' disp='+c.display+' flex='+c.flex+' ov='+c.overflow+' style='+(e.getAttribute('style')||'').slice(0,80));}
              o.chain=chain2.reverse().slice(0,14);}
            o.blocking=[].slice.call(document.querySelectorAll('[blocking],link[rel~=expect]')).map(function(e){return e.outerHTML.slice(0,120)});
            o.inertCount=document.querySelectorAll('[inert]').length;o.dialogs=document.querySelectorAll('dialog,[role=dialog]').length;
            o.htmlClass=document.documentElement.className.toString().slice(0,80);
            o.sheets=[].slice.call(document.styleSheets).length;
            o.badRes=performance.getEntriesByType('resource').filter(function(r){return r.responseStatus>=400||r.transferSize===0&&r.decodedBodySize===0&&r.initiatorType!=='other'}).slice(0,8).map(function(r){return r.initiatorType+' '+(r.responseStatus||'?')+' '+r.name.slice(0,90)});
            o.resCount=performance.getEntriesByType('resource').length;
            o.css=[].slice.call(document.querySelectorAll('link[rel~=stylesheet],style')).map(function(e){var sh=e.sheet;var n=-1;try{n=sh?sh.cssRules.length:-2}catch(x){n=-3}
              return e.tagName+' '+(e.href||'').slice(0,70)+' rules='+n+' media='+(e.media||'')});
            o.rootRules=[];try{[].slice.call(document.styleSheets).forEach(function(sh){try{[].slice.call(sh.cssRules).forEach(function(r){var t=r.cssText||'';
              if(/(^|[\s,])(html|body|:root)[\s,{]/.test(t.slice(0,60))&&/height/.test(t))o.rootRules.push(t.slice(0,160))})}catch(x){}})}catch(x){}
            o.rootRules=o.rootRules.slice(0,10);
            return JSON.stringify(o)})()"""
    }
}
