package com.martyniuk.ytshortsblocker

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Pure Kotlin matching rules separated from Android framework types for easy unit testing.
 */
object ShortsLabelMatcher {
    private val SHORTS_LABEL_REGEX = Regex(
        pattern = """^shorts(?:\s*$|[\s,:;•·\-–—(].*)$""",
        option = RegexOption.IGNORE_CASE
    )

    fun isShortsTabLabel(raw: CharSequence?): Boolean {
        val text = raw?.toString()?.trim() ?: return false
        if (text.isEmpty() || text.length > 80) return false
        return SHORTS_LABEL_REGEX.matches(text)
    }

    fun isValidBottomTabBounds(
        left: Int,
        top: Int,
        right: Int,
        bottom: Int,
        screenWidth: Int,
        screenHeight: Int
    ): Boolean {
        if (screenWidth <= 0 || screenHeight <= 0) return false
        val width = right - left
        val height = bottom - top
        if (width < 32 || height < 32) return false
        // A bottom nav tab is narrower than half the screen and sits in the bottom ~28% of screen.
        if (width > (screenWidth * 0.55f).toInt()) return false
        if (height > (screenHeight * 0.22f).toInt()) return false
        if (left < -10 || right > screenWidth + 10) return false
        if (top < (screenHeight * 0.72f).toInt()) return false
        if (bottom > screenHeight + 24) return false
        return true
    }
}

data class ShortsTabInfo(
    val bounds: Rect,
    val isSelected: Boolean,
    val homeTabNode: AccessibilityNodeInfo?
)

object ShortsDetector {

    const val YOUTUBE_PACKAGE = "com.google.android.youtube"

    private const val PIVOT_BAR_ID = "$YOUTUBE_PACKAGE:id/pivot_bar"

    /**
     * Known YouTube Android view IDs specific to the vertical Shorts player (ReelWatchFragment).
     * We always require visible-to-user + non-empty bounds to avoid matching cached off-screen fragments.
     */
    private val SHORTS_PLAYER_VIEW_IDS = listOf(
        "$YOUTUBE_PACKAGE:id/reel_recycler",
        "$YOUTUBE_PACKAGE:id/reel_watch_fragment_root",
        "$YOUTUBE_PACKAGE:id/reel_player_page_container",
        "$YOUTUBE_PACKAGE:id/reel_watch_player",
        "$YOUTUBE_PACKAGE:id/reel_player_underlay",
        "$YOUTUBE_PACKAGE:id/reel_progress_bar",
        "$YOUTUBE_PACKAGE:id/shorts_player_view",
        "$YOUTUBE_PACKAGE:id/reel_dyn_like",
        "$YOUTUBE_PACKAGE:id/reel_dyn_comment",
        "$YOUTUBE_PACKAGE:id/reel_dyn_share",
        "$YOUTUBE_PACKAGE:id/reel_dyn_remix",
        "$YOUTUBE_PACKAGE:id/reel_multi_format_link",
        "$YOUTUBE_PACKAGE:id/reel_channel_bar"
    )

    private val BOTTOM_SHEET_VIEW_IDS = listOf(
        "$YOUTUBE_PACKAGE:id/design_bottom_sheet",
        "$YOUTUBE_PACKAGE:id/bottom_sheet_list",
        "$YOUTUBE_PACKAGE:id/modal_bottom_sheet",
        "$YOUTUBE_PACKAGE:id/engagement_panel_wrapper",
        "$YOUTUBE_PACKAGE:id/coordinator_bottom_sheet"
    )

    fun isShortsPlayerVisible(root: AccessibilityNodeInfo): Boolean {
        val rect = Rect()
        for (viewId in SHORTS_PLAYER_VIEW_IDS) {
            val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
            if (nodes.isNullOrEmpty()) continue
            for (node in nodes) {
                if (node.isVisibleToUser) {
                    node.getBoundsInScreen(rect)
                    if (rect.width() > 20 && rect.height() > 20) {
                        return true
                    }
                }
            }
        }
        return false
    }

    fun findShortsTab(
        root: AccessibilityNodeInfo,
        screenWidth: Int,
        screenHeight: Int
    ): ShortsTabInfo? {
        // 1. Primary path: locate YouTube's official pivot_bar container.
        val pivotBars = root.findAccessibilityNodeInfosByViewId(PIVOT_BAR_ID)
        if (!pivotBars.isNullOrEmpty()) {
            for (pivotBar in pivotBars) {
                if (!pivotBar.isVisibleToUser) continue
                val found = findShortsTabInsidePivotBar(pivotBar, screenWidth, screenHeight)
                if (found != null) return found
            }
        }

        // 2. Fallback path: if YouTube ever renames pivot_bar, scan the bottom edge of the tree.
        return findShortsTabFallback(root, screenWidth, screenHeight, depth = 0)
    }

    fun isCoveredByBottomSheet(root: AccessibilityNodeInfo, targetRect: Rect): Boolean {
        val sheetRect = Rect()
        for (viewId in BOTTOM_SHEET_VIEW_IDS) {
            val nodes = root.findAccessibilityNodeInfosByViewId(viewId)
            if (nodes.isNullOrEmpty()) continue
            for (node in nodes) {
                if (!node.isVisibleToUser) continue
                node.getBoundsInScreen(sheetRect)
                if (sheetRect.width() > 50 && sheetRect.height() > 50 &&
                    Rect.intersects(sheetRect, targetRect)
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun findShortsTabInsidePivotBar(
        pivotBar: AccessibilityNodeInfo,
        screenWidth: Int,
        screenHeight: Int
    ): ShortsTabInfo? {
        val tabs = collectClickableTabs(pivotBar, maxDepth = 3)
        if (tabs.isEmpty()) return null

        val homeTab = tabs.firstOrNull()
        val rect = Rect()

        for (tab in tabs) {
            if (!tab.isVisibleToUser) continue
            if (!matchesShortsNode(tab, maxDepth = 3)) continue

            tab.getBoundsInScreen(rect)
            if (ShortsLabelMatcher.isValidBottomTabBounds(
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight
                )
            ) {
                return ShortsTabInfo(
                    bounds = Rect(rect),
                    isSelected = isNodeOrChildSelected(tab, maxDepth = 2),
                    homeTabNode = if (homeTab != tab) homeTab else null
                )
            }
        }
        return null
    }

    private fun collectClickableTabs(
        node: AccessibilityNodeInfo,
        maxDepth: Int
    ): List<AccessibilityNodeInfo> {
        val result = mutableListOf<AccessibilityNodeInfo>()
        fun walk(current: AccessibilityNodeInfo, depth: Int) {
            if (depth > maxDepth) return
            for (i in 0 until current.childCount) {
                val child = current.getChild(i) ?: continue
                if (child.isClickable) {
                    result.add(child)
                } else {
                    walk(child, depth + 1)
                }
            }
        }
        walk(node, 0)
        return result
    }

    private fun findShortsTabFallback(
        node: AccessibilityNodeInfo,
        screenWidth: Int,
        screenHeight: Int,
        depth: Int
    ): ShortsTabInfo? {
        if (depth > 10) return null

        if (node.isClickable && node.isVisibleToUser) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            if (ShortsLabelMatcher.isValidBottomTabBounds(
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                    screenWidth = screenWidth,
                    screenHeight = screenHeight
                ) && matchesShortsNode(node, maxDepth = 2)
            ) {
                return ShortsTabInfo(
                    bounds = rect,
                    isSelected = isNodeOrChildSelected(node, maxDepth = 2),
                    homeTabNode = null
                )
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findShortsTabFallback(child, screenWidth, screenHeight, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun matchesShortsNode(node: AccessibilityNodeInfo, maxDepth: Int): Boolean {
        if (ShortsLabelMatcher.isShortsTabLabel(node.contentDescription) ||
            ShortsLabelMatcher.isShortsTabLabel(node.text)
        ) {
            return true
        }
        if (maxDepth <= 0) return false
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (matchesShortsNode(child, maxDepth - 1)) return true
        }
        return false
    }

    private fun isNodeOrChildSelected(node: AccessibilityNodeInfo, maxDepth: Int): Boolean {
        if (node.isSelected) return true
        if (maxDepth <= 0) return false
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (isNodeOrChildSelected(child, maxDepth - 1)) return true
        }
        return false
    }
}
