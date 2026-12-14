package com.example.service

import android.content.Context
import com.example.domain.AppCaseMode
import com.example.util.BrowserHelper
import kotlinx.coroutines.flow.StateFlow

class FloatingBrowserService : BaseFloatingBrowserService(slotIndex = 0) {

    companion object {
        val openTabs: StateFlow<List<FloatingBrowserTabInfo>>
            get() = FloatingBrowserCoordinator.allTabs

        fun hasActiveRedeemPageFor(mode: AppCaseMode): Boolean =
            FloatingBrowserCoordinator.hasActiveRedeemPageFor(mode)

        fun openFloatingBrowser(
            context: Context,
            url: String = BrowserHelper.DEFAULT_REDEEM_URL,
            slotIndex: Int = 0,
            profilePackage: String? = null,
            profileLabel: String = "Main Profile"
        ) {
            FloatingBrowserCoordinator.openFloatingBrowser(
                context = context,
                url = url,
                slotIndex = slotIndex,
                profilePackage = profilePackage,
                profileLabel = profileLabel
            )
        }

        fun restoreTab(context: Context, tabId: Int, slotIndex: Int = 0) {
            FloatingBrowserCoordinator.restoreTab(context, slotIndex, tabId)
        }

        fun minimizeTab(context: Context, tabId: Int, slotIndex: Int = 0) {
            FloatingBrowserCoordinator.minimizeTab(context, slotIndex, tabId)
        }

        fun closeTab(context: Context, tabId: Int, slotIndex: Int = 0) {
            FloatingBrowserCoordinator.closeTab(context, slotIndex, tabId)
        }

        fun closeAll(context: Context) {
            FloatingBrowserCoordinator.closeAll(context)
        }
    }
}
