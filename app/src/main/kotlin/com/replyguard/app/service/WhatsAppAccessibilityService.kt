package com.replyguard.app.service

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.replyguard.app.ReplyGuardApp
import com.replyguard.app.domain.BubbleDirection
import com.replyguard.app.domain.ContactMatch
import com.replyguard.app.domain.ContactMatcher
import com.replyguard.app.domain.EngineEvent
import com.replyguard.app.domain.MessageSource

class WhatsAppAccessibilityService : AccessibilityService() {

  private var inTargetChat = false
  private var matchedPersonKey = "ashima"
  private var matchedContactName = "Ashima"
  private var lastBubbleDirection = BubbleDirection.UNKNOWN
  private var lastTargetChatSeenAtMs = 0L

  private val screenStateReceiver =
    object : BroadcastReceiver() {
      override fun onReceive(context: Context?, intent: Intent?) {
        val action = intent?.action ?: return
        val app = applicationContext as? ReplyGuardApp ?: return

        if (action == Intent.ACTION_SCREEN_OFF) {
          val nowMs = System.currentTimeMillis()
          val recentlyInChat = inTargetChat || (nowMs - lastTargetChatSeenAtMs) <= RECENT_CHAT_WINDOW_MS
          if (recentlyInChat) {
            // Take one fresh reading of the last bubble right before screen-off
            rootInActiveWindow?.let { root ->
              val freshDir = detectLastBubbleDirection(root)
              if (freshDir != BubbleDirection.UNKNOWN) {
                lastBubbleDirection = freshDir
              }
            }
            inTargetChat = false
            app.reminderEngine.dispatch(
              EngineEvent.LeftTargetChat(
                lastBubbleDirection = lastBubbleDirection,
                viaLockOrMinimize = true,
              ),
              personKey = matchedPersonKey,
            )
          }
        } else if (action == Intent.ACTION_USER_PRESENT) {
          // On unlock, re-scan WhatsApp immediately in case a silent message arrived while locked
          val root = rootInActiveWindow ?: return
          val pkg = root.packageName?.toString() ?: return
          if (pkg in ReplyNotificationListenerService.WHATSAPP_PACKAGES) {
            inspectWhatsAppWindow(root, app, event = null)
          }
        }
      }
    }

  override fun onServiceConnected() {
    super.onServiceConnected()
    val filter =
      IntentFilter().apply {
        addAction(Intent.ACTION_SCREEN_OFF)
        addAction(Intent.ACTION_USER_PRESENT)
      }
    registerReceiver(screenStateReceiver, filter, RECEIVER_NOT_EXPORTED)
  }

  override fun onDestroy() {
    super.onDestroy()
    runCatching { unregisterReceiver(screenStateReceiver) }
  }

  override fun onInterrupt() {
    // No-op
  }

  override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    if (event == null) return
    val pkg = event.packageName?.toString() ?: return
    val app = applicationContext as? ReplyGuardApp ?: return

    // If user switched to a non-WhatsApp app while previously in a watched chat -> minimized/left
    if (pkg !in ReplyNotificationListenerService.WHATSAPP_PACKAGES) {
      if (inTargetChat) {
        inTargetChat = false
        app.reminderEngine.dispatch(
          EngineEvent.LeftTargetChat(
            lastBubbleDirection = lastBubbleDirection,
            viaLockOrMinimize = true,
          ),
          personKey = matchedPersonKey,
        )
      }
      return
    }

    val root = rootInActiveWindow ?: return
    inspectWhatsAppWindow(root, app, event)
  }

  private fun inspectWhatsAppWindow(
    root: AccessibilityNodeInfo,
    app: ReplyGuardApp,
    event: AccessibilityEvent?,
  ) {
    val settings = app.repository.settings.value

    // Check for explicit send button tap inside target chat
    if (inTargetChat && event?.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
      val sourceId = event.source?.viewIdResourceName.orEmpty()
      val contentDesc = event.source?.contentDescription?.toString()?.lowercase().orEmpty()
      if (sourceId.endsWith(":id/send") || contentDesc == "send") {
        lastBubbleDirection = BubbleDirection.OUTGOING
        app.reminderEngine.dispatch(
          EngineEvent.OutgoingReplyDetected(MessageSource.WHATSAPP),
          personKey = matchedPersonKey,
        )
        return
      }
    }

    val conversationTitle = findConversationTitle(root)
    val conversationSubtitle = findConversationSubtitle(root)
    val isGroup = ContactMatcher.looksLikeGroupSubtitle(conversationSubtitle)

    if (conversationTitle != null && (!isGroup || settings.watchGroupChats)) {
      val matched =
        ContactMatcher.matchWatchedPerson(
          candidateTitle = conversationTitle,
          watchedNames = settings.watchedNames,
          partialMatch = settings.partialMatch,
        )
          ?: if (isGroup && settings.watchGroupChats && !conversationSubtitle.isNullOrBlank()) {
            settings.watchedNames.firstOrNull { name ->
              name.isNotBlank() && conversationSubtitle.contains(name.trim(), ignoreCase = true)
            }?.let { raw ->
              ContactMatch(personKey = raw.trim().lowercase(), personName = raw.trim())
            }
          } else {
            null
          }

      if (matched != null) {
        val bubbleDir = detectLastBubbleDirection(root)
        if (bubbleDir != BubbleDirection.UNKNOWN) {
          if (inTargetChat && lastBubbleDirection == BubbleDirection.INCOMING && bubbleDir == BubbleDirection.OUTGOING) {
            app.reminderEngine.dispatch(
              EngineEvent.OutgoingReplyDetected(MessageSource.WHATSAPP),
              personKey = matched.personKey,
            )
          }
          lastBubbleDirection = bubbleDir
        }

        lastTargetChatSeenAtMs = System.currentTimeMillis()
        if (!inTargetChat || matchedPersonKey != matched.personKey) {
          inTargetChat = true
          matchedPersonKey = matched.personKey
          matchedContactName = matched.personName
          app.reminderEngine.dispatch(
            EngineEvent.EnteredTargetChat(
              contactName = matched.personName,
              lastBubbleDirection = lastBubbleDirection,
            ),
            personKey = matched.personKey,
          )
        }
        return
      }
    }

    // We are in WhatsApp, but NOT in a watched chat (either chat list or another person's chat)
    if (inTargetChat) {
      inTargetChat = false
      app.reminderEngine.dispatch(
        EngineEvent.LeftTargetChat(
          lastBubbleDirection = lastBubbleDirection,
          viaLockOrMinimize = false,
        ),
        personKey = matchedPersonKey,
      )
    }

    // Check main chat list for an unread badge on a watched row
    detectUnreadWatchedRow(root, settings.watchedNames, settings.partialMatch)?.let { unreadMatch ->
      app.reminderEngine.dispatch(
        EngineEvent.UnreadRowDetected(unreadMatch.personName),
        personKey = unreadMatch.personKey,
      )
    }
  }

  private fun findConversationTitle(root: AccessibilityNodeInfo): String? {
    for (id in TITLE_IDS) {
      val nodes = root.findAccessibilityNodeInfosByViewId(id)
      val text = nodes.firstOrNull()?.text?.toString()?.trim()
      if (!text.isNullOrEmpty()) return text
    }
    return null
  }

  private fun findConversationSubtitle(root: AccessibilityNodeInfo): String? {
    for (id in SUBTITLE_IDS) {
      val nodes = root.findAccessibilityNodeInfosByViewId(id)
      val text = nodes.firstOrNull()?.text?.toString()?.trim()
      if (!text.isNullOrEmpty()) return text
    }
    return null
  }

  /**
   * Determines whether the bottom-most visible message bubble in a WhatsApp chat is INCOMING or
   * OUTGOING using a two-tier strategy:
   * 1. Presence of WhatsApp's delivery-status tick view inside the bottom-most message row.
   * 2. Horizontal layout alignment fallback (outgoing bubbles align right, incoming align left).
   */
  private fun detectLastBubbleDirection(root: AccessibilityNodeInfo): BubbleDirection {
    val listNode =
      LIST_IDS.firstNotNullOfOrNull { id ->
        root.findAccessibilityNodeInfosByViewId(id).firstOrNull()
      } ?: return BubbleDirection.UNKNOWN

    val childCount = listNode.childCount
    if (childCount <= 0) return BubbleDirection.UNKNOWN

    val screenWidth = resources.displayMetrics.widthPixels
    val listRect = Rect()
    listNode.getBoundsInScreen(listRect)

    for (i in childCount - 1 downTo 0) {
      val row = listNode.getChild(i) ?: continue
      // Tier 1: Delivery tick status icon exists only on outgoing messages
      if (hasAnyViewId(row, STATUS_TICK_IDS)) {
        return BubbleDirection.OUTGOING
      }
      // Tier 2: Horizontal bounds of the message text/bubble inside the row
      val rowRect = Rect()
      row.getBoundsInScreen(rowRect)
      if (rowRect.height() > 20 && rowRect.width() > 40) {
        // Inspect direct/nested bubble container bounds
        val bubbleRect = findBubbleBounds(row, screenWidth)
        if (bubbleRect != null) {
          val leftMargin = bubbleRect.left - listRect.left
          val rightMargin = listRect.right - bubbleRect.right
          if (leftMargin > rightMargin + screenWidth * 0.12f) return BubbleDirection.OUTGOING
          if (rightMargin > leftMargin + screenWidth * 0.12f) return BubbleDirection.INCOMING
        }
      }
    }
    return BubbleDirection.UNKNOWN
  }

  private fun findBubbleBounds(node: AccessibilityNodeInfo, screenWidth: Int): Rect? {
    for (id in BUBBLE_CONTENT_IDS) {
      val match = node.findAccessibilityNodeInfosByViewId(id).firstOrNull()
      if (match != null) {
        val r = Rect()
        match.getBoundsInScreen(r)
        if (r.width() in 40..(screenWidth * 0.85).toInt()) return r
      }
    }
    return null
  }

  private fun hasAnyViewId(node: AccessibilityNodeInfo, ids: List<String>): Boolean {
    for (id in ids) {
      if (node.findAccessibilityNodeInfosByViewId(id).isNotEmpty()) return true
    }
    return false
  }

  private fun detectUnreadWatchedRow(
    root: AccessibilityNodeInfo,
    watchedNames: List<String>,
    partialMatch: Boolean,
  ): ContactMatch? {
    for (rowId in CHAT_ROW_IDS) {
      val rows = root.findAccessibilityNodeInfosByViewId(rowId)
      for (row in rows) {
        val nameNode =
          ROW_CONTACT_IDS.firstNotNullOfOrNull { id ->
            row.findAccessibilityNodeInfosByViewId(id).firstOrNull()
          }
        val name = nameNode?.text?.toString()?.trim() ?: continue
        val matched =
          ContactMatcher.matchWatchedPerson(name, watchedNames, partialMatch) ?: continue

        val hasUnreadBadge =
          UNREAD_BADGE_IDS.any { id ->
            val badge = row.findAccessibilityNodeInfosByViewId(id).firstOrNull()
            val countText = badge?.text?.toString()?.trim()
            !countText.isNullOrEmpty() && countText != "0"
          }
        if (hasUnreadBadge) return matched
      }
    }
    return null
  }

  companion object {
    private const val RECENT_CHAT_WINDOW_MS = 10_000L

    private val TITLE_IDS =
      listOf(
        "com.whatsapp:id/conversation_contact_name",
        "com.whatsapp.w4b:id/conversation_contact_name",
      )

    private val SUBTITLE_IDS =
      listOf(
        "com.whatsapp:id/conversation_contact_status",
        "com.whatsapp.w4b:id/conversation_contact_status",
      )

    private val LIST_IDS =
      listOf(
        "android:id/list",
        "com.whatsapp:id/list",
        "com.whatsapp.w4b:id/list",
      )

    private val STATUS_TICK_IDS =
      listOf(
        "com.whatsapp:id/status",
        "com.whatsapp.w4b:id/status",
      )

    private val BUBBLE_CONTENT_IDS =
      listOf(
        "com.whatsapp:id/message_text",
        "com.whatsapp.w4b:id/message_text",
        "com.whatsapp:id/main_layout",
        "com.whatsapp.w4b:id/main_layout",
      )

    private val CHAT_ROW_IDS =
      listOf(
        "com.whatsapp:id/contact_row_container",
        "com.whatsapp.w4b:id/contact_row_container",
      )

    private val ROW_CONTACT_IDS =
      listOf(
        "com.whatsapp:id/conversations_row_contact_name",
        "com.whatsapp.w4b:id/conversations_row_contact_name",
      )

    private val UNREAD_BADGE_IDS =
      listOf(
        "com.whatsapp:id/conversations_row_message_count",
        "com.whatsapp.w4b:id/conversations_row_message_count",
      )
  }
}
