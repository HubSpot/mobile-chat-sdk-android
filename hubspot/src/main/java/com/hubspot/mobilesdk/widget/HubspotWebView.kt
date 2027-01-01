/*************************************************
 * HubspotWebView.kt
 * Hubspot Mobile SDK
 *
 * Copyright (c) 2024 Hubspot, Inc.
 ************************************************/
package com.hubspot.mobilesdk.widget

import android.content.Context
import android.util.AttributeSet
import android.webkit.WebView
import androidx.lifecycle.coroutineScope
import androidx.lifecycle.findViewTreeLifecycleOwner
import com.hubspot.mobilesdk.BuildConfig
import com.hubspot.mobilesdk.HubspotManager
import com.hubspot.mobilesdk.config.HubspotConfigError
import com.hubspot.mobilesdk.errorhandling.NetworkError
import com.hubspot.mobilesdk.firebase.PushNotificationChatData
import com.hubspot.mobilesdk.usecases.CompileAndUploadMetaDataUseCase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import timber.log.Timber
import java.util.Locale

/**
 * HubspotWebView class is used for setting a custom headers, setting a user agent string
 * It also loads the chat url including email and token
 */

class HubspotWebView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : WebView(context, attrs, defStyleAttr) {
    private var manager: HubspotManager = HubspotManager.getInstance(context)
    private var hsThreadId: String? = null

    private val hubspotWebViewClient = HubspotWebViewClient()

    private val defaultUserAgent: String? = settings.userAgentString

    private var isChatWiringInstalled = false
    private var chatScreenCloseListener: (() -> Unit)? = null
    private val onThreadIdFetched: (HubspotWebViewClient.JsEvents) -> Unit = { event ->
        when (event) {
            is HubspotWebViewClient.JsEvents.WebViewHostCloseEvent -> handleChatScreenCloseEvent()
            is HubspotWebViewClient.JsEvents.PostConversationIdEvent -> handleConversationIdEvent()
        }
    }

    private fun handleChatScreenCloseEvent() {
        chatScreenCloseListener?.invoke()
            ?: Timber.e("HubspotWebView:Close chat screen listener undefined")
    }

    private fun handleConversationIdEvent() {
        findViewTreeLifecycleOwner()?.lifecycle?.coroutineScope?.launch(Dispatchers.IO) {
            when {
                !hsThreadId.isNullOrBlank() -> {
                    try {
                        CompileAndUploadMetaDataUseCase(manager, context)
                            .setParameters(hsThreadId.toString())
                            .execute()
                    } catch (error: NetworkError) {
                        Timber.e(error.errorMessage ?: HubspotConfigError.MetaDataAPIFailure.message)
                    }
                }

                else -> {
                    try {
                        if (hubspotWebViewClient.jsBridge.isConversationIdAvailable()) {
                            CompileAndUploadMetaDataUseCase(manager, context)
                                .setParameters(hubspotWebViewClient.jsBridge.retrieveConversationId())
                                .execute()
                        }
                    } catch (error: NetworkError) {
                        Timber.e(error.errorMessage ?: HubspotConfigError.MetaDataAPIFailure.message)
                    }
                }
            }
        }
    }

    /**
     * This show method shows the ChatURL which updates the chatflow if it is passed as an argument
     * It also manages the UserAgent for Mobile and integrated javascript to load the widget
     * It embeds an extra header for the language changes
     * Finally, it loads the URL including all the changes
     */
    fun show(chatFlow: String? = null, pushData: PushNotificationChatData? = null) {
        this.hsThreadId = pushData?.threadId
        val chatURL = try {
            manager.configure()
            manager.chatURL(chatFlow, pushData)
        } catch (error: Exception) {
            Timber.e(
                error,
                "Hubspot SDK is not configured — check that hubspot-info.json exists in your app's assets folder and defines environment ('qa' or 'prod'), hublet, portalId and defaultChatFlow, or configure the SDK programmatically with those values"
            )
            return
        }
        isFocusableInTouchMode = true
        settings.userAgentString = "$defaultUserAgent$HUBSPOT_MOBILE_CONFIG/${BuildConfig.version}"
        settings.javaScriptEnabled = true

        if (!isChatWiringInstalled) {
            webViewClient = hubspotWebViewClient
            hubspotWebViewClient.setActionAfterJsEvaluation(onThreadIdFetched)
            addJavascriptInterface(hubspotWebViewClient.jsBridge, JAVASCRIPT_INTERFACE_NAME)
            isChatWiringInstalled = true
        }

        val headers = HashMap<String, String>()
        headers["Accept-Language"] = Locale.getDefault().toString()
        loadUrl(chatURL, headers)
    }

    /**
     * Add callback to listen to the chat screen close events from the WebView
     */
    fun addChatScreenCloseListener(listener: () -> Unit) {
        this.chatScreenCloseListener = listener
    }

    /**
     * @suppress("NOT_DOCUMENTED")
     */
    companion object {
        const val HUBSPOT_MOBILE_CONFIG = " HubspotMobileSDK"
        const val JAVASCRIPT_INTERFACE_NAME = "nativeApp"
    }
}