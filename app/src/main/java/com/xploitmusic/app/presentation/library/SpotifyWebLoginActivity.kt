package com.xploitmusic.app.presentation.library

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import com.xploitmusic.app.BuildConfig
import com.xploitmusic.app.data.local.SpotifyWebSessionStore
import com.xploitmusic.app.data.remote.SpotifyCookie
import com.xploitmusic.app.data.remote.SpotifyWebTokenClient
import com.xploitmusic.app.data.remote.SpotifyWebTokenParser
import okhttp3.OkHttpClient

/**
 * Login de Spotify en una pantalla propia.
 *
 * Es una Activity aparte (y no un WebView dentro de Compose) porque en este dispositivo el WebView
 * incrustado pinta el fondo de la página pero no el contenido. Aquí se dibuja con aceleración por
 * hardware desactivada, que es la única forma fiable de ver la página en este teléfono.
 *
 * El token no se pide a mano: `get_access_token` rechaza las peticiones sueltas (403). Se deja que
 * el reproductor web de Spotify lo pida y se captura su respuesta con un gancho en `fetch`.
 */
class SpotifyWebLoginActivity : Activity() {

    private lateinit var webView: WebView
    private lateinit var loadingIndicator: ProgressBar
    private lateinit var errorView: TextView
    private val tokenClient by lazy { SpotifyWebTokenClient(OkHttpClient()) }
    private var delivered = false
    private var wentToPlayer = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#121212"))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(32, 24, 16, 8)
            setBackgroundColor(Color.parseColor("#121212"))
        }
        val headerTitle = TextView(this).apply {
            text = "Iniciar sesión en Spotify"
            setTextColor(Color.parseColor("#F4F7FA"))
            textSize = 18f
            layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1f
            )
        }
        val closeButton = TextView(this).apply {
            text = "Cerrar"
            setTextColor(Color.parseColor("#6FA8D3"))
            textSize = 14f
            setPadding(16, 12, 16, 12)
            setOnClickListener { onBackPressed() }
        }
        header.addView(headerTitle)
        header.addView(closeButton)
        root.addView(header)

        // Aviso: Google bloquea su login dentro de un WebView, así que hay que entrar con correo.
        val hint = TextView(this).apply {
            text = "Inicia sesión en Spotify. Si tu cuenta usa Google, entra con correo y contraseña."
            setTextColor(Color.parseColor("#A7B1BA"))
            textSize = 13f
            setPadding(32, 24, 32, 24)
            setBackgroundColor(Color.parseColor("#121212"))
        }
        root.addView(hint)

        val container = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }

        webView = WebView(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
            setBackgroundColor(Color.parseColor("#121212"))
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
            settings.userAgentString = DESKTOP_USER_AGENT
            CookieManager.getInstance().setAcceptCookie(true)
            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
            addJavascriptInterface(TokenBridge(), "XploitToken")
            webViewClient = object : WebViewClient() {
                /**
                 * El reproductor pide el token con un TOTP en la URL. Si se ve la petición, se
                 * repite desde la app con la cookie y ese mismo TOTP; así no depende de que el
                 * gancho de JavaScript llegue a tiempo.
                 */
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? {
                    val url = request.url
                    if (url.toString().contains("get_access_token")) {
                        val totp = url.getQueryParameter("totp")
                        Log.d(TAG, "token request seen totp=${totp != null}")
                        if (!totp.isNullOrBlank()) tryTokenWithTotp(totp)
                    }
                    return null
                }

                override fun onPageStarted(view: WebView, url: String?, favicon: android.graphics.Bitmap?) {
                    loadingIndicator.visibility = View.VISIBLE
                    errorView.visibility = View.GONE
                    if (url != null && url.startsWith(OPEN_SPOTIFY)) {
                        view.evaluateJavascript(TOKEN_HOOK_JS, null)
                    }
                }

                override fun onReceivedError(
                    view: WebView,
                    request: WebResourceRequest,
                    error: WebResourceError
                ) {
                    if (request.isForMainFrame) {
                        Log.d(TAG, "network error ${error.description}")
                        loadingIndicator.visibility = View.GONE
                        errorView.visibility = View.VISIBLE
                    }
                }

                override fun onPageFinished(view: WebView, url: String?) {
                    Log.d(TAG, "finished ${url?.substringBefore('?')}")
                    loadingIndicator.visibility = View.GONE
                    if (url == null) return
                    if (url.startsWith(OPEN_SPOTIFY)) return
                    // Tras el login Spotify deja al usuario en la vista general de su cuenta.
                    // Ahí se salta al reproductor, que es quien pide el token.
                    if (isLoggedInPage(url) && !wentToPlayer) {
                        wentToPlayer = true
                        Log.d(TAG, "going to web player for token")
                        view.loadUrl("$OPEN_SPOTIFY/")
                    }
                }
            }
            loadUrl(LOGIN_URL)
        }

        loadingIndicator = ProgressBar(this).apply {
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = android.view.Gravity.CENTER }
        }

        errorView = TextView(this).apply {
            text = "No se pudo cargar Spotify. Revisa tu conexión y toca aquí para reintentar."
            setTextColor(Color.parseColor("#FF6B6B"))
            textSize = 14f
            setPadding(32, 32, 32, 32)
            gravity = Gravity.CENTER
            visibility = View.GONE
            setOnClickListener {
                errorView.visibility = View.GONE
                loadingIndicator.visibility = View.VISIBLE
                webView.loadUrl(LOGIN_URL)
            }
        }

        container.addView(webView)
        container.addView(loadingIndicator)
        container.addView(
            errorView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { gravity = Gravity.TOP }
        )
        root.addView(container)
        setContentView(root)
    }

    /** Recibe la respuesta de `get_access_token` que pide el propio reproductor web. */
    private inner class TokenBridge {
        @JavascriptInterface
        fun onToken(json: String) {
            runOnUiThread { handleToken(json) }
        }
    }

    private fun tryTokenWithTotp(totp: String) {
        if (delivered) return
        val cookie = SpotifyCookie.extractSpDc(
            CookieManager.getInstance().getCookie(OPEN_SPOTIFY)
        ) ?: return
        Thread {
            val result = kotlinx.coroutines.runBlocking { tokenClient.fetchToken(cookie, totp) }
            result.onSuccess { token ->
                runOnUiThread { deliverToken(token.accessToken, token.expiresAt, cookie) }
            }
        }.start()
    }

    private fun handleToken(json: String) {
        if (delivered) return
        val token = SpotifyWebTokenParser.parse(json) ?: run {
            Log.d(TAG, "token still anonymous")
            return
        }
        val cookie = SpotifyCookie.extractSpDc(
            CookieManager.getInstance().getCookie(OPEN_SPOTIFY)
        ) ?: SpotifyCookie.extractSpDc(
            CookieManager.getInstance().getCookie("https://accounts.spotify.com")
        )
        deliverToken(token.accessToken, token.expiresAt, cookie)
    }

    private fun deliverToken(accessToken: String, expiresAt: Long, cookie: String?) {
        if (delivered) return
        delivered = true
        if (cookie != null) {
            SpotifyWebSessionStore(applicationContext).saveCookie(cookie)
        }
        Log.d(TAG, "user token captured")
        setResult(
            RESULT_OK,
            Intent()
                .putExtra(EXTRA_SP_DC, cookie)
                .putExtra(EXTRA_TOKEN, accessToken)
                .putExtra(EXTRA_EXPIRES_AT, expiresAt)
        )
        finish()
    }

    /**
     * Cualquier página de Spotify que no sea el propio formulario de entrada sirve: tras el login
     * Spotify redirige a la vista general de la cuenta (`accounts.spotify.com/overview`).
     */
    private fun isLoggedInPage(url: String): Boolean {
        val uri = Uri.parse(url)
        val host = uri.host ?: return false
        if (host != "accounts.spotify.com" && host != "open.spotify.com") return false
        val path = uri.path.orEmpty()
        return !path.contains("login") && !path.contains("signup") && !path.contains("password")
    }

    override fun onBackPressed() {
        setResult(RESULT_CANCELED)
        finish()
    }

    override fun onDestroy() {
        webView.stopLoading()
        webView.destroy()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SP_DC = "sp_dc"
        const val EXTRA_TOKEN = "token"
        const val EXTRA_EXPIRES_AT = "expires_at"
        private const val LOGIN_URL = "https://accounts.spotify.com/es/login"
        private const val OPEN_SPOTIFY = "https://open.spotify.com"
        private const val TAG = "SpotifyWebLogin"

        /**
         * Se anuncia como Chrome de escritorio: con UA móvil Spotify ofrece el salto a su app y
         * deja el WebView en blanco; con UA de escritorio sirve el formulario de siempre.
         */
        private const val DESKTOP_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        /**
         * Envuelve `fetch` y `XMLHttpRequest` para quedarse con la respuesta de
         * `get_access_token`, que el reproductor web pide con su propio TOTP. La petición directa
         * desde la app devuelve 403, por eso hay que copiar la que ya hace la página.
         */
        private val TOKEN_HOOK_JS = """
            (function () {
              if (window.__xploitHooked) return;
              window.__xploitHooked = true;
              function report(text) {
                try { XploitToken.onToken(String(text)); } catch (e) {}
              }
              function isToken(url) {
                return typeof url === 'string' && url.indexOf('get_access_token') >= 0;
              }
              var originalFetch = window.fetch;
              if (originalFetch) {
                window.fetch = function (input, init) {
                  var url = (typeof input === 'string') ? input : (input && input.url) || '';
                  var promise = originalFetch.apply(this, arguments);
                  if (isToken(url)) {
                    promise.then(function (response) {
                      return response.clone().text();
                    }).then(report).catch(function () {});
                  }
                  return promise;
                };
              }
              var originalOpen = XMLHttpRequest.prototype.open;
              var originalSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.open = function (method, url) {
                this.__xploitUrl = url;
                return originalOpen.apply(this, arguments);
              };
              XMLHttpRequest.prototype.send = function () {
                var xhr = this;
                if (isToken(xhr.__xploitUrl)) {
                  xhr.addEventListener('load', function () { report(xhr.responseText); });
                }
                return originalSend.apply(this, arguments);
              };
            })();
        """.trimIndent()
    }
}
