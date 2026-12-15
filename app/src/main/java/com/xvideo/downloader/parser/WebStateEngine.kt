package com.xvideo.downloader.parser

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 通用 WebView 页面状态提取引擎 —— 供小红书（__INITIAL_STATE__.note）与
 * B 站图文动态（__INITIAL_STATE__ opus/动态数据）等「数据在页面 JS 全局状态里」
 * 的平台复用。模式与 DouyinWebEngine 一致：
 *   1x1 不可见 WebView 自然加载页面（保留 xsec_token 等风控参数），
 *   轮询 evaluateJavascript 执行注入的提取脚本，直到 accept 通过或超时。
 *
 * 每个解析器持有独立实例（内部 AtomicBoolean 保证同时只跑一个 WebView）；
 * 不同平台解析器之间可并行（各自一个 1x1 WebView 内存开销可控）。
 */
class WebStateEngine(private val timeoutMs: Long = 30_000) {

    private val active = AtomicBoolean(false)
    private var pendingCb: ((String) -> Unit)? = null

    /**
     * 加载 url 并轮询执行 js 脚本（脚本应 return 一段 JSON 字符串），
     * accept(parsed) 返回 true 时结束并回调 parsed.toString()；超时回调
     * {"error":"..."}。
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun parse(
        context: Context,
        url: String,
        userAgent: String,
        js: String,
        accept: (JSONObject) -> Boolean,
        onResult: (String) -> Unit,
    ) {
        Handler(Looper.getMainLooper()).post {
            if (!active.compareAndSet(false, true)) {
                onResult(JSONObject().put("error", "已有解析任务进行中，请稍候").toString())
                return@post
            }
            pendingCb = onResult

            val main = Handler(Looper.getMainLooper())
            var wv: WebView? = null
            var alive = true
            var pollTick = 0

            fun finish(json: String) {
                if (!active.compareAndSet(true, false)) return
                alive = false
                val cb = pendingCb
                pendingCb = null
                try {
                    (wv?.parent as? ViewGroup)?.removeView(wv)
                    wv?.removeAllViews()
                    wv?.destroy()
                } catch (_: Exception) {}
                wv = null
                main.post { cb?.invoke(json) }
            }

            fun fail(msg: String) = finish(JSONObject().put("error", msg).toString())

            wv = WebView(context.applicationContext).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadsImagesAutomatically = false // 只要状态数据，不渲染图片省内存
                settings.userAgentString = userAgent
                settings.cacheMode = WebSettings.LOAD_NO_CACHE
                CookieManager.getInstance().setAcceptCookie(true)
            }

            wv!!.webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): Boolean {
                    val scheme = request?.url?.scheme ?: return false
                    return scheme != "http" && scheme != "https"
                }

                override fun onRenderProcessGone(
                    view: WebView?,
                    detail: RenderProcessGoneDetail?,
                ): Boolean {
                    if (!active.get() || !alive) return true
                    fail("页面渲染进程崩溃，请重试")
                    return true
                }
            }

            val maxTicks = (timeoutMs / 500L).toInt()
            fun poll() {
                if (!active.get() || !alive) return
                if (pollTick++ > maxTicks) {
                    fail("页面加载超时（内容可能需要登录后查看）")
                    return
                }
                wv?.evaluateJavascript(js) { raw ->
                    if (!active.get() || !alive) return@evaluateJavascript
                    val parsed = raw
                        ?.takeIf { it != "null" && it.isNotBlank() && it.length > 2 }
                        ?.let { runCatching { JSONObject(it) }.getOrNull() }
                    if (parsed != null && parsed.optBoolean("found") && accept(parsed)) {
                        finish(parsed.toString())
                    } else {
                        main.postDelayed(::poll, 500)
                    }
                }
            }

            val root = (context as? Activity)?.findViewById<ViewGroup>(android.R.id.content)
            root?.addView(wv, ViewGroup.LayoutParams(1, 1))
            wv!!.loadUrl(url)
            main.postDelayed({ poll() }, 1500)
        }
    }
}
